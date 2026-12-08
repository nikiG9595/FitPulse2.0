package com.fitpulse;

import com.fitpulse.model.entity.*;
import com.fitpulse.model.enums.ContentStatus;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.repository.AdminAuditEntryRepository;
import com.fitpulse.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;

/** /admin/users end to end: blocking, sessions, deletion, protections, the log, and the renamed gym's old address. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@Transactional
class AdminUserManagementIntegrationTest {
    private static final String PASSWORD = "password123";

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired AdminAuditEntryRepository audit;
    @Autowired PasswordEncoder passwords;
    @Autowired EntityManager entities;

    @Test void blockedUserCannotSignInAndSeesTheSupportAddress() throws Exception {
        User member = account("blk", UserRole.MEMBER);
        member.block("Спам в коментарите", LocalDateTime.now());
        users.saveAndFlush(member);

        mvc.perform(formLogin("/login").user(member.getUsername()).password(PASSWORD))
                .andExpect(redirectedUrl("/login?blocked"))
                .andExpect(unauthenticated());
        // A wrong password says nothing about the block.
        mvc.perform(formLogin("/login").user(member.getUsername()).password("wrong-password"))
                .andExpect(redirectedUrl("/login?error"));

        String page = mvc.perform(get("/login").param("blocked", "")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("Профилът ти е блокиран.", "mailto:fitpulse.support.bg@gmail.com")
                .doesNotContain("Спам в коментарите");
    }

    @Test void blockingEndsTheActiveSessionAndUnblockingAllowsSignInAgain() throws Exception {
        User admin = account("adm", UserRole.ADMIN);
        User member = account("ses", UserRole.MEMBER);
        var login = mvc.perform(formLogin("/login").user(member.getUsername()).password(PASSWORD))
                .andExpect(authenticated()).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(get("/profile").session(session)).andExpect(status().isOk());
        entities.flush();
        entities.clear();
        assertThat(users.findById(member.getId()).orElseThrow().getLastLoginAt()).isNotNull();

        mvc.perform(post("/admin/users/{id}/block", member.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf())
                        .param("reason", "Обиди към други потребители"))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("success", "Потребителят е блокиран. Активните му сесии са прекратени."));
        assertThat(users.findById(member.getId()).orElseThrow().isBlocked()).isTrue();

        mvc.perform(get("/profile").session(session)).andExpect(redirectedUrl("/login?blocked"));
        assertThat(session.isInvalid()).isTrue();

        String adminPage = page("/admin/users?status=blocked", admin);
        assertThat(adminPage).contains(member.getUsername(), "Обиди към други потребители", "Разблокирай", "Дневник на действията");

        mvc.perform(post("/admin/users/{id}/unblock", member.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf()))
                .andExpect(flash().attribute("success", "Потребителят е разблокиран."));
        mvc.perform(formLogin("/login").user(member.getUsername()).password(PASSWORD)).andExpect(authenticated());

        var actions = audit.findTop50ByOrderByCreatedAtDescIdDesc().stream()
                .filter(entry -> member.getId().equals(entry.getTargetId())).toList();
        assertThat(actions).extracting(AdminAuditEntry::getAction)
                .containsExactlyInAnyOrder(AdminAuditEntry.Action.BLOCK, AdminAuditEntry.Action.UNBLOCK);
        assertThat(actions).allSatisfy(entry -> assertThat(entry.getActorUsername()).isEqualTo(admin.getUsername()));
        assertThat(actions).filteredOn(entry -> entry.getAction() == AdminAuditEntry.Action.BLOCK)
                .extracting(AdminAuditEntry::getReason).containsExactly("Обиди към други потребители");
    }

    @Test void regularUserHasNoAccessToAdministration() throws Exception {
        User member = account("reg", UserRole.MEMBER);
        User other = account("oth", UserRole.MEMBER);
        mvc.perform(get("/admin/users").with(user(member.getUsername()).roles("MEMBER"))).andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/{id}/delete", other.getId()).with(user(member.getUsername()).roles("MEMBER")).with(csrf())
                .param("confirmUsername", other.getUsername())).andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/{id}/block", other.getId()).with(user(member.getUsername()).roles("MEMBER")).with(csrf())
                .param("reason", "x")).andExpect(status().isForbidden());
        assertThat(users.findById(other.getId())).get().extracting(User::isBlocked).isEqualTo(false);
    }

    @Test void theLastAdministratorCannotBeDeletedOrBlocked() throws Exception {
        User admin = account("last", UserRole.ADMIN);
        // Within this test's transaction (rolled back), every other administrator becomes a member.
        entities.createQuery("update User u set u.role = :member where u.role = :admin and u.id <> :id")
                .setParameter("member", UserRole.MEMBER).setParameter("admin", UserRole.ADMIN).setParameter("id", admin.getId())
                .executeUpdate();
        entities.clear();

        mvc.perform(post("/admin/users/{id}/delete", admin.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf())
                        .param("confirmUsername", admin.getUsername()))
                .andExpect(flash().attribute("error", "Това е последният администратор. Първо направете друг потребител администратор."));
        mvc.perform(post("/admin/users/{id}/block", admin.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf())
                        .param("reason", "test"))
                .andExpect(flash().attribute("error", "Това е последният администратор. Първо направете друг потребител администратор."));
        assertThat(users.findById(admin.getId())).get().extracting(User::isBlocked).isEqualTo(false);
        assertThat(audit.findTop50ByOrderByCreatedAtDescIdDesc()).noneMatch(entry -> admin.getId().equals(entry.getTargetId()));
    }

    @Test void anAdministratorCannotBlockOrDeleteThemselves() throws Exception {
        User admin = account("me", UserRole.ADMIN);
        account("second", UserRole.ADMIN);
        mvc.perform(post("/admin/users/{id}/delete", admin.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf())
                        .param("confirmUsername", admin.getUsername()))
                .andExpect(flash().attribute("error", "Не можете да блокирате или изтриете собствения си акаунт."));
        assertThat(users.findById(admin.getId())).isPresent();
    }

    @Test void deletionNeedsTheUsernameRemovesPersonalDataAndAnonymizesComments() throws Exception {
        User admin = account("del", UserRole.ADMIN);
        User member = account("gone", UserRole.MEMBER);
        Gym gym = gym("Delete test gym", "delete-test-gym-" + UUID.randomUUID().toString().substring(0, 8));
        Review review = new Review();
        review.setGym(gym);
        review.setUser(member);
        review.setComment("Чиста зала, приятен персонал.");
        review.setAdminReviewed(true);
        entities.persist(review);
        ProgressRecord weight = new ProgressRecord();
        weight.setUser(member);
        weight.setRecordedAt(LocalDate.now());
        weight.setWeight(new BigDecimal("80.5"));
        entities.persist(weight);
        FavoriteGym favorite = new FavoriteGym();
        favorite.setUser(member);
        favorite.setGym(gym);
        entities.persist(favorite);
        entities.flush();

        mvc.perform(post("/admin/users/{id}/delete", member.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf())
                        .param("confirmUsername", "not-the-name"))
                .andExpect(flash().attribute("error", "За потвърждение въведете точно потребителското име."));
        assertThat(users.findById(member.getId())).isPresent();

        mvc.perform(post("/admin/users/{id}/delete", member.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf())
                        .param("confirmUsername", member.getUsername()))
                .andExpect(flash().attribute("success", "Потребителят и личните му данни са изтрити окончателно."));
        entities.clear();

        assertThat(users.findById(member.getId())).isEmpty();
        assertThat(count("select count(p) from ProgressRecord p where p.id = :id", weight.getId())).isZero();
        assertThat(count("select count(f) from FavoriteGym f where f.id = :id", favorite.getId())).isZero();
        Review kept = entities.find(Review.class, review.getId());
        assertThat(kept).isNotNull();
        assertThat(kept.getUser()).isNull();
        assertThat(kept.getComment()).isEqualTo("Чиста зала, приятен персонал.");

        String gymPage = mvc.perform(get("/gyms/" + gym.getSlug())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(gymPage).contains("Изтрит потребител", "Чиста зала, приятен персонал.").doesNotContain(member.getUsername());

        assertThat(page("/admin/users", admin)).contains("Изтриване", member.getUsername(), admin.getUsername());
    }

    @Test void adminCanHideAPublicProfile() throws Exception {
        User admin = account("hid", UserRole.ADMIN);
        User member = account("pub", UserRole.MEMBER);
        member.setPublicProfile(true);
        users.saveAndFlush(member);
        assertThat(page("/admin/users?q=" + member.getUsername(), admin)).contains("/admin/users/" + member.getId() + "/hide-profile");

        mvc.perform(post("/admin/users/{id}/hide-profile", member.getId()).with(user(admin.getUsername()).roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("success", "Публичният профил е скрит."));
        entities.flush();
        entities.clear();
        assertThat(users.findById(member.getId()).orElseThrow().isPublicProfile()).isFalse();
    }

    @Test void searchFindsByNameAndEmailAndFiltersByStatus() throws Exception {
        User admin = account("sea", UserRole.ADMIN);
        User member = account("findme", UserRole.MEMBER);
        member.setEmail("unique-" + member.getUsername() + "@mail.test");
        users.saveAndFlush(member);
        assertThat(page("/admin/users?q=" + member.getUsername().toUpperCase(), admin)).contains(member.getEmail());
        assertThat(page("/admin/users?q=unique-" + member.getUsername(), admin)).contains(member.getUsername());
        assertThat(page("/admin/users?status=blocked&q=" + member.getUsername(), admin)).doesNotContain(member.getEmail());
    }

    @Test void oldRheaAddressRedirectsToAdeoPerformance() throws Exception {
        // Apply the real V44 migration (minus its CREATE TABLE, which Hibernate already made) to a gym under the old name.
        Gym rhea = gym("Sport & Beauty Club RHEA", "rhea-sport-beauty-ruse");
        rhea.setDescription("Sport & Beauty Club RHEA в Бизнес парк Русе.");
        GymPhoto oldPhoto = new GymPhoto();
        oldPhoto.setGym(rhea);
        oldPhoto.setImageUrl("/images/gyms/rea-fitness-ruse-01-optimized.jpg");
        oldPhoto.setAltText(rhea.getName());
        oldPhoto.setCoverPhoto(true);
        entities.persist(oldPhoto);
        entities.flush();
        runMigration("V44__adeo_performance_gym.sql");
        entities.clear();

        mvc.perform(get("/gyms/rhea-sport-beauty-ruse"))
                .andExpect(status().isMovedPermanently())
                .andExpect(redirectedUrl("/gyms/adeo-performance-ruse"));
        String page = mvc.perform(get("/gyms/adeo-performance-ruse")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("Adeo Performance в Бизнес парк Русе.", "class=\"gym-placeholder\"", "<span class=\"gym-placeholder-mark\">AP</span>")
                .doesNotContain("RHEA", "rea-fitness-ruse");

        // V46 then gives the gym its own photos: 01 is the cover and replaces the placeholder. Running it twice adds nothing.
        runMigration("V46__adeo_performance_photos.sql");
        runMigration("V46__adeo_performance_photos.sql");
        entities.clear();
        String withPhotos = mvc.perform(get("/gyms/adeo-performance-ruse")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(withPhotos).containsPattern("(?s)gym-detail-cover[^>]*adeo-performance-ruse-01.webp.*gym-detail-photos.*adeo-performance-ruse-02.webp")
                .containsPattern("class=\"gym-detail-fallback\"[^>]*hidden=\"hidden\"");
        assertThat(entities.createQuery("select count(p) from GymPhoto p where p.gym.slug = 'adeo-performance-ruse'", Long.class)
                .getSingleResult()).isEqualTo(2L);
        mvc.perform(get("/images/gyms/adeo-performance-ruse-01.webp")).andExpect(status().isOk());

        // V47 makes the new photo 03 the cover; 01 and 02 stay in the gallery. The old address still redirects.
        runMigration("V47__gym_covers_and_xs_gym.sql");
        entities.clear();
        String newCover = mvc.perform(get("/gyms/adeo-performance-ruse")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(newCover).containsPattern("(?s)gym-detail-cover[^>]*adeo-performance-ruse-03.webp.*gym-detail-photos.*adeo-performance-ruse-01.webp.*adeo-performance-ruse-02.webp");
        mvc.perform(get("/gyms/rhea-sport-beauty-ruse")).andExpect(redirectedUrl("/gyms/adeo-performance-ruse"));
    }

    @Test void xsGymIsInTheCatalogAndMaxGymAndOlimpiaGetCovers() throws Exception {
        City ruse = entities.createQuery("select c from City c where c.slug = 'ruse'", City.class).getResultStream().findFirst().orElseGet(() -> {
            City city = new City();
            city.setName("Русе");
            city.setSlug("ruse");
            entities.persist(city);
            return city;
        });
        Gym max = gym("Max Gym", "max-gym-ruse");
        Gym olimpia = gym("Фитнес клуб „Олимпия“", "fitness-olimpia-ruse");
        max.setCity(ruse);
        olimpia.setCity(ruse);
        entities.flush();
        runMigration("V47__gym_covers_and_xs_gym.sql");
        runMigration("V47__gym_covers_and_xs_gym.sql");
        entities.clear();

        String catalog = mvc.perform(get("/gyms").param("city", "ruse")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(catalog).contains("XS Gym", "/images/gyms/xs-gym-ruse-01.webp", "/images/gyms/max-gym-ruse-01.webp", "/images/gyms/fitness-olimpia-ruse-01.webp");
        String xs = mvc.perform(get("/gyms/xs-gym-ruse")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(xs).contains("XS Gym", "Фитнес в центъра на Русе.", "Николаевска“ 12, Център", "+359 886 708 507", "06:30–23:00")
                .containsPattern("gym-detail-cover[^>]*xs-gym-ruse-01.webp");
        Gym saved = entities.createQuery("select g from Gym g where g.slug = 'xs-gym-ruse'", Gym.class).getSingleResult();
        assertThat(saved.getWebsiteUrl()).isNull();
        assertThat(saved.getServices()).isNull();
        assertThat(saved.getLatitude()).isEqualByComparingTo("43.843000");
        // Running the migration twice adds neither a second gym nor second photos.
        assertThat(entities.createQuery("select count(p) from GymPhoto p where p.gym.slug in ('xs-gym-ruse', 'max-gym-ruse', 'fitness-olimpia-ruse')", Long.class)
                .getSingleResult()).isEqualTo(3L);
        for (String image : new String[]{"xs-gym-ruse-01", "max-gym-ruse-01", "fitness-olimpia-ruse-01", "adeo-performance-ruse-03"})
            mvc.perform(get("/images/gyms/" + image + ".webp")).andExpect(status().isOk());
    }

    /** Runs a real Flyway script on the H2 test database, minus CREATE TABLE (Hibernate already made the tables). */
    private void runMigration(String file) throws java.io.IOException {
        String sql = new String(new ClassPathResource("db/migration/" + file).getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .replaceAll("(?m)^--.*$", "");
        for (String statement : sql.split(";")) {
            if (statement.isBlank() || statement.strip().startsWith("CREATE TABLE")) continue;
            entities.createNativeQuery(statement).executeUpdate();
        }
    }

    private long count(String query, Object id) {
        return entities.createQuery(query, Long.class).setParameter("id", id).getSingleResult();
    }

    private String page(String url, User admin) throws Exception {
        return mvc.perform(get(url).with(user(admin.getUsername()).roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private Gym gym(String name, String slug) {
        City city = new City();
        city.setName("City " + UUID.randomUUID().toString().substring(0, 8));
        city.setSlug("city-" + UUID.randomUUID().toString().substring(0, 8));
        entities.persist(city);
        Gym gym = new Gym();
        gym.setCity(city);
        gym.setName(name);
        gym.setSlug(slug);
        gym.setAddress("Бизнес парк Русе");
        gym.setDescription("Test description");
        gym.setStatus(ContentStatus.PUBLISHED);
        entities.persist(gym);
        return gym;
    }

    private User account(String prefix, UserRole role) {
        User account = new User();
        account.setUsername(prefix + UUID.randomUUID().toString().substring(0, 10));
        account.setEmail(account.getUsername() + "@example.com");
        account.setPassword(passwords.encode(PASSWORD));
        account.setRole(role);
        return users.saveAndFlush(account);
    }
}
