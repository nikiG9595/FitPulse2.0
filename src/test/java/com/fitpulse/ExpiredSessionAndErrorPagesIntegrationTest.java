package com.fitpulse;

import com.fitpulse.model.entity.User;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.repository.UserRepository;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Sign-in with a stale CSRF token (iPhone home-screen app, autofill) and the FitPulse error pages. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@Transactional
class ExpiredSessionAndErrorPagesIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    User account;

    @BeforeEach void setup() {
        account = new User();
        account.setUsername("csrf" + UUID.randomUUID().toString().substring(0, 10));
        account.setEmail(account.getUsername() + "@example.com");
        account.setPassword(passwords.encode("password123"));
        account.setRole(UserRole.MEMBER);
        users.saveAndFlush(account);
    }

    @Test void signInWithAnInvalidCsrfTokenGoesBackToSignInInsteadOf403() throws Exception {
        mvc.perform(post("/login").with(csrf().useInvalidToken())
                        .param("username", account.getUsername()).param("password", "password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired"))
                .andExpect(unauthenticated());
        // A missing token is treated the same, and a safe return target is kept.
        mvc.perform(post("/login").param("username", account.getUsername()).param("password", "password123")
                        .param("returnTo", "/programs"))
                .andExpect(redirectedUrl("/login?expired&returnTo=%2Fprograms"));
        // An outside address is never used as the return target.
        mvc.perform(post("/login").with(csrf().useInvalidToken()).param("returnTo", "https://evil.example/"))
                .andExpect(redirectedUrl("/login?expired"));
    }

    @Test void theSignInPageSaysTheSessionExpiredAndIsNeverStored() throws Exception {
        String html = mvc.perform(get("/login").param("expired", ""))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("Сесията изтече, опитай пак.")
                .contains("name=\"_csrf\"")
                .containsPattern("name=\"username\"[^>]*autocomplete=\"username\"")
                .containsPattern("name=\"password\"[^>]*autocomplete=\"current-password\"");
        assertThat(mvc.perform(get("/login")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("Сесията изтече");
        mvc.perform(get("/register")).andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test void aSignedInUserWithAStaleTokenGoesToTheStartPage() throws Exception {
        // e.g. autofill submitted the form twice: the first post signed in and replaced the token.
        mvc.perform(post("/login").with(user(account.getUsername()).roles("MEMBER")).with(csrf().useInvalidToken())
                        .param("username", account.getUsername()).param("password", "password123"))
                .andExpect(redirectedUrl("/"));
    }

    @Test void fetchRequestsWithAStaleTokenStillGetA403() throws Exception {
        mvc.perform(post("/login").with(csrf().useInvalidToken()).header("Sec-Fetch-Mode", "cors"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/login").with(csrf().useInvalidToken()).header("Accept", "application/json"))
                .andExpect(status().isForbidden());
    }

    @Test void errorPagesUseTheFitPulseDesignInBothLanguages() throws Exception {
        assertErrorPage(403, "bg", "Нямаш достъп до тази страница");
        assertErrorPage(404, "bg", "Страницата не е намерена");
        assertErrorPage(500, "bg", "Нещо се обърка при нас");
        assertErrorPage(503, "bg", "Нещо се обърка при нас");
        assertErrorPage(400, "bg", "Възникна проблем");
        assertErrorPage(404, "en", "Page not found");
        assertErrorPage(500, "en", "Something went wrong on our side");
        assertErrorPage(403, "en", "Back to home");
    }

    @Test void aForbiddenPageRendersTheFitPulse403PageForAMember() throws Exception {
        // The real 403 path: Security sends the error, Boot renders error/403.
        mvc.perform(get("/admin").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/error").accept(org.springframework.http.MediaType.TEXT_HTML).with(user(account.getUsername()).roles("MEMBER"))
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 403).requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/admin"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Нямаш достъп до тази страница")));
    }

    @Test void theServiceWorkerNeverCachesSignInOrHtml() throws Exception {
        String worker = mvc.perform(get("/service-worker.js")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(worker).contains("v5`").contains("login|logout|register").contains("mime !== 'text/html'")
                .contains("request.mode === 'navigate'");
    }

    private void assertErrorPage(int status, String language, String text) throws Exception {
        String html = mvc.perform(get("/error").accept(org.springframework.http.MediaType.TEXT_HTML).cookie(new jakarta.servlet.http.Cookie("fitpulse-language", language))
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, status)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/somewhere"))
                .andExpect(status().is(status))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).as(status + " " + language).contains(text).contains("Fit<span>Pulse</span>")
                .contains("class=\"auth-card error-card\"").contains("href=\"/\"")
                .doesNotContain("Whitelabel");
    }
}
