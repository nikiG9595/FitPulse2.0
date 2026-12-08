package com.fitpulse.service;

import com.fitpulse.model.entity.AdminSectionSeen;
import com.fitpulse.model.entity.AdminSectionSeen.Section;
import com.fitpulse.model.entity.User;
import com.fitpulse.repository.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.Map;

/**
 * The admin's red dot: new users, support messages, gym reviews and gym suggestions
 * since the admin last opened the matching admin section. Only for ADMIN accounts.
 */
@Service
public class AdminNotifications {
    private final UserRepository users;
    private final SupportMessageRepository messages;
    private final ReviewRepository reviews;
    private final ReviewReportRepository reports;
    private final GymSuggestionRepository suggestions;
    private final AdminSectionSeenRepository seen;
    private final TransactionTemplate writes;

    public AdminNotifications(UserRepository users, SupportMessageRepository messages, ReviewRepository reviews, ReviewReportRepository reports,
                              GymSuggestionRepository suggestions, AdminSectionSeenRepository seen,
                              PlatformTransactionManager transactions) {
        this.users = users;
        this.messages = messages;
        this.reviews = reviews;
        this.reports = reports;
        this.suggestions = suggestions;
        this.seen = seen;
        this.writes = new TransactionTemplate(transactions);
    }

    /** New items per section. Callers check the ADMIN role (the advice) or are under /admin/**. */
    public Map<Section, Long> newCounts(String username) {
        var counts = new EnumMap<Section, Long>(Section.class);
        for (Section section : Section.values()) counts.put(section, 0L);
        User admin = admin(username);
        if (admin == null) return counts;
        var since = new EnumMap<Section, LocalDateTime>(Section.class);
        seen.findByAdminId(admin.getId()).forEach(row -> since.put(row.getSection(), row.getSeenAt()));
        for (Section section : Section.values()) {
            LocalDateTime from = since.get(section);
            // A new admin starts from now: history before their first look is not "new".
            if (from == null) markSeen(username, section);
            else counts.put(section, count(section, from));
        }
        return counts;
    }

    /** The signed-in admin opened this section. */
    public void markSeen(Section section) {
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null) markSeen(authentication.getName(), section);
    }

    /** The admin opened this section: what is there now is no longer new. */
    public void markSeen(String username, Section section) {
        User admin = admin(username);
        if (admin == null) return;
        try {
            writes.executeWithoutResult(status -> {
                var row = seen.findByAdminId(admin.getId()).stream().filter(s -> s.getSection() == section).findFirst();
                if (row.isPresent()) row.get().setSeenAt(LocalDateTime.now());
                else seen.save(new AdminSectionSeen(admin.getId(), section, LocalDateTime.now()));
            });
        } catch (DataIntegrityViolationException alreadyMarked) {
            // A parallel request (double click) created the row first; that one counts.
        }
    }

    private long count(Section section, LocalDateTime from) {
        return switch (section) {
            case USERS -> users.countByCreatedAtAfter(from);
            case MESSAGES -> messages.countByCreatedAtAfter(from);
            case REVIEWS -> reviews.countByCreatedAtAfter(from) + reports.countByCreatedAtAfter(from);
            case SUGGESTIONS -> suggestions.countByCreatedAtAfter(from);
        };
    }

    private User admin(String username) {
        if (username == null) return null;
        return users.findByUsername(username).orElse(null);
    }
}
