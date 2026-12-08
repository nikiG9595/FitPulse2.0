package com.fitpulse.service;

import com.fitpulse.exception.FitPulseException;
import com.fitpulse.model.entity.AdminAuditEntry;
import com.fitpulse.model.entity.User;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.repository.AdminAuditEntryRepository;
import com.fitpulse.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /admin/users: search, block/unblock, permanent deletion and the log of these actions. */
@Service
public class AdminUserService {
    public static final int PAGE_SIZE = 25;
    public static final int REASON_LIMIT = 500;
    private static final Logger LOGGER = LoggerFactory.getLogger(AdminUserService.class);

    private final UserRepository users;
    private final AdminAuditEntryRepository audit;
    private final UserService userService;
    private final AccountLockouts lockouts;
    private final ObjectProvider<ProfilePhotos> profilePhotos;
    @PersistenceContext
    private EntityManager entities;

    public AdminUserService(UserRepository users, AdminAuditEntryRepository audit, UserService userService,
                            AccountLockouts lockouts, ObjectProvider<ProfilePhotos> profilePhotos) {
        this.users = users;
        this.audit = audit;
        this.userService = userService;
        this.lockouts = lockouts;
        this.profilePhotos = profilePhotos;
    }

    /** status: "active", "blocked" or anything else for all. Newest registrations first. */
    @Transactional(readOnly = true)
    public Page<User> search(String query, String status, int page) {
        String q = query == null || query.isBlank() ? null : "%" + query.strip().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        Boolean blocked = "blocked".equals(status) ? Boolean.TRUE : "active".equals(status) ? Boolean.FALSE : null;
        var order = Sort.by(Sort.Order.desc("createdAt").nullsLast(), Sort.Order.asc("username"));
        return users.adminSearch(q, blocked, PageRequest.of(Math.max(0, page), PAGE_SIZE, order));
    }

    @Transactional(readOnly = true)
    public long blockedCount() {
        return users.countByBlockedTrue();
    }

    @Transactional(readOnly = true)
    public List<AdminAuditEntry> recentActions() {
        return audit.findTop50ByOrderByCreatedAtDescIdDesc();
    }

    @Transactional
    public void hideProfile(UUID id) {
        users.findById(id).orElseThrow(() -> new FitPulseException("Потребителят не е намерен.")).setPublicProfile(false);
    }

    @Transactional
    public void block(UUID id, String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) throw new FitPulseException("Напишете причина за блокирането.");
        if (why.length() > REASON_LIMIT) throw new FitPulseException("Причината трябва да е до 500 знака.");
        User actor = userService.getCurrentUser();
        User target = guarded(actor, id);
        if (target.isBlocked()) throw new FitPulseException("Потребителят вече е блокиран.");
        target.block(why, LocalDateTime.now());
        audit.save(new AdminAuditEntry(AdminAuditEntry.Action.BLOCK, actor, target, why, LocalDateTime.now()));
        // Every session of the user ends at its next request.
        lockouts.revoke(target.getId());
        LOGGER.info("User blocked: userId={}, byUserId={}", target.getId(), actor.getId());
    }

    @Transactional
    public void unblock(UUID id) {
        User actor = userService.getCurrentUser();
        User target = users.lockForLibrary(id).orElseThrow(() -> new FitPulseException("Потребителят не е намерен."));
        if (!target.isBlocked()) throw new FitPulseException("Потребителят не е блокиран.");
        target.unblock();
        audit.save(new AdminAuditEntry(AdminAuditEntry.Action.UNBLOCK, actor, target, null, LocalDateTime.now()));
        afterCommit(() -> lockouts.restore(target.getId()));
        LOGGER.info("User unblocked: userId={}, byUserId={}", target.getId(), actor.getId());
    }

    /**
     * Deletes the account and its personal data for good. Public gym comments stay, signed "Изтрит потребител".
     * confirmation must be the user's exact username.
     */
    @Transactional
    public String delete(UUID id, String confirmation) {
        User actor = userService.getCurrentUser();
        User target = guarded(actor, id);
        if (confirmation == null || !confirmation.strip().equals(target.getUsername()))
            throw new FitPulseException("За потвърждение въведете точно потребителското име.");
        String username = target.getUsername();
        audit.save(new AdminAuditEntry(AdminAuditEntry.Action.DELETE, actor, target, null, LocalDateTime.now()));
        lockouts.revoke(target.getId());
        erase(target);
        UUID removed = target.getId();
        afterCommit(() -> {
            ProfilePhotos photos = profilePhotos.getIfAvailable();
            try {
                if (photos != null) photos.remove(removed);
            } catch (java.io.IOException e) {
                LOGGER.warn("Profile photo of deleted user could not be removed: userId={}", removed);
            }
        });
        LOGGER.info("User deleted: userId={}, byUserId={}", removed, actor.getId());
        return username;
    }

    /** The target, after the protections: never the last active administrator, never yourself. */
    private User guarded(User actor, UUID id) {
        // Lock the administrators first (same order for every caller), then the target.
        List<User> admins = users.lockAdmins();
        User target = users.lockForLibrary(id).orElseThrow(() -> new FitPulseException("Потребителят не е намерен."));
        long activeAdmins = admins.stream().filter(admin -> !admin.isBlocked()).count();
        if (target.getRole() == UserRole.ADMIN && !target.isBlocked() && activeAdmins <= 1)
            throw new FitPulseException("Това е последният администратор. Първо направете друг потребител администратор.");
        if (target.getId().equals(actor.getId()))
            throw new FitPulseException("Не можете да блокирате или изтриете собствения си акаунт.");
        return target;
    }

    /** Child rows first; the database has no cascading deletes for most of them. */
    private void erase(User user) {
        UUID id = user.getId();
        String[] personal = {
                "delete from WorkoutSessionSet s where s.session.id in (select w.id from WorkoutSession w where w.user.id = :id)",
                "delete from WorkoutSession w where w.user.id = :id",
                "delete from WorkoutSet s where s.workoutLog.id in (select l.id from WorkoutLog l where l.user.id = :id)",
                "delete from WorkoutLog l where l.user.id = :id",
                "delete from WorkoutEvent e where e.user.id = :id",
                "delete from UserProgramItem i where i.userProgram.id in (select p.id from UserProgram p where p.user.id = :id)",
                "delete from UserProgram p where p.user.id = :id",
                "delete from ShoppingCheck c where c.plan.id in (select p.id from UserMealPlan p where p.user.id = :id)",
                "delete from MealPlanMenuVersion v where v.planId in (select p.id from UserMealPlan p where p.user.id = :id)",
                "delete from PersonalMealOverride o where o.planId in (select p.id from UserMealPlan p where p.user.id = :id)",
                "delete from DailyMealIntake d where d.user.id = :id",
                "delete from UserMealPlan p where p.user.id = :id",
                "delete from OffPlanEntry e where e.user.id = :id",
                "delete from ExcludedFood f where f.user.id = :id",
                "delete from ProgressRecord r where r.user.id = :id",
                "delete from BodyMeasurement m where m.user.id = :id",
                "delete from FavoriteGym f where f.user.id = :id",
                "delete from AdminSectionSeen s where s.adminId = :id",
                // Public content stays, without the author.
                "update ReviewReport r set r.reporter = null where r.reporter.id = :id",
                "update Review r set r.user = null where r.user.id = :id",
                "update GymSuggestion s set s.submittedBy = null where s.submittedBy.id = :id"
        };
        for (String statement : personal) entities.createQuery(statement).setParameter("id", id).executeUpdate();
        // Legacy questionnaire table without an entity (only in databases migrated by Flyway).
        if (tableExists("fitness_questionnaires")) {
            entities.createNativeQuery("delete from fitness_questionnaires where user_id = :id").setParameter("id", id).executeUpdate();
        }
        entities.createQuery("delete from User u where u.id = :id").setParameter("id", id).executeUpdate();
        entities.detach(user);
    }

    private boolean tableExists(String name) {
        Number count = (Number) entities.createNativeQuery(
                "select count(*) from information_schema.tables where lower(table_name) = :name and table_schema = database()")
                .setParameter("name", name).getSingleResult();
        return count.longValue() > 0;
    }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
