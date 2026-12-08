package com.fitpulse;

import com.fitpulse.model.entity.AdminSectionSeen;
import com.fitpulse.model.entity.AdminSectionSeen.Section;
import com.fitpulse.model.entity.User;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.repository.AdminSectionSeenRepository;
import com.fitpulse.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The admin red dot: lit by new items, cleared by opening the section, never shown to regular users. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@Transactional
class AdminNotificationsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired AdminSectionSeenRepository seen;
    User admin;
    User member;

    @BeforeEach void setup() {
        admin = account("adm", UserRole.ADMIN);
        // The admin last looked at every section a minute ago; the member registered after that.
        for (Section section : Section.values())
            seen.saveAndFlush(new AdminSectionSeen(admin.getId(), section, LocalDateTime.now().minusMinutes(1)));
        member = account("mem", UserRole.MEMBER);
    }

    @Test void regularUserNeverSeesTheDot() throws Exception {
        String page = page("/profile", member, "MEMBER");
        assertThat(page).doesNotContain("nav-notification-dot").doesNotContain("admin-menu-dot");
    }

    @Test void newUserLightsTheDotUntilTheAdminOpensUsers() throws Exception {
        String profile = page("/profile", admin, "ADMIN");
        assertThat(profile).contains("nav-notification-dot").contains("admin-menu-dot");
        assertThat(page("/admin", admin, "ADMIN")).contains("admin-new-badge");

        page("/admin/users", admin, "ADMIN");

        assertThat(page("/profile", admin, "ADMIN")).doesNotContain("nav-notification-dot").doesNotContain("admin-menu-dot");
        assertThat(page("/admin", admin, "ADMIN")).doesNotContain("admin-new-badge");
    }

    private String page(String url, User who, String role) throws Exception {
        return mvc.perform(get(url).with(user(who.getUsername()).roles(role)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private User account(String prefix, UserRole role) {
        User account = new User();
        account.setUsername(prefix + UUID.randomUUID().toString().substring(0, 10));
        account.setEmail(account.getUsername() + "@example.com");
        account.setPassword("x");
        account.setRole(role);
        return users.saveAndFlush(account);
    }
}
