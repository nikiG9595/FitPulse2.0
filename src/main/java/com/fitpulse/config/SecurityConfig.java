package com.fitpulse.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

@Configuration
public class SecurityConfig {
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, AuthReturnNavigation navigation, org.springframework.beans.factory.ObjectProvider<GoogleLogin> googleProvider, org.springframework.beans.factory.ObjectProvider<com.fitpulse.service.AccountLockouts> lockoutsProvider) throws Exception {
        // Blocked and deleted users lose their sessions at once (absent in web-layer slice tests).
        var lockouts = lockoutsProvider.getIfAvailable();
        if (lockouts != null) {
            http.addFilterAfter(new RevokedSessionFilter(lockouts), org.springframework.security.web.context.SecurityContextHolderFilter.class);
        }
        GoogleLogin google = googleProvider.getIfAvailable();
        if (google != null && google.isEnabled()) {
            http.oauth2Login(login -> login.clientRegistrationRepository(google.clients()).loginPage("/login")
                    .userInfoEndpoint(info -> info.oidcUserService(google::authenticate))
                    .successHandler((request, response, authentication) -> {
                        if (google.finish(request)) {
                            response.sendRedirect(response.encodeRedirectURL(request.getContextPath() + "/profile/edit?googleLinked"));
                        } else {
                            navigation.onAuthenticationSuccess(request, response, authentication);
                        }
                    }).failureHandler(google::failure));
        }
        return http.addFilterBefore(new ProfilePhotoUploadFilter(),
                        org.springframework.security.web.csrf.CsrfFilter.class)
                .authorizeHttpRequests(auth -> auth
                        // The FitPulse error pages must render for everyone, guests included.
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers("/error").permitAll()
                        // Match every HTTP method explicitly, independently of MVC handler matching.
                        // Keep these protected namespaces before all public/static-resource rules.
                        .requestMatchers(
                                new AntPathRequestMatcher("/meal-plans"),
                                new AntPathRequestMatcher("/meal-plans/**"),
                                new AntPathRequestMatcher("/programs"),
                                new AntPathRequestMatcher("/programs/**"),
                                new AntPathRequestMatcher("/training-sessions"),
                                new AntPathRequestMatcher("/training-sessions/**")
                        ).authenticated()
                        .requestMatchers(new AntPathRequestMatcher("/suggest-gym"), new AntPathRequestMatcher("/suggest-gym/**")).authenticated()
                        .requestMatchers("/support", "/about").permitAll()
                        .requestMatchers(HttpMethod.GET, "/terms", "/privacy", "/cookies", "/js/media-preferences.js").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/terms", "/privacy", "/cookies").permitAll()
                        .requestMatchers(HttpMethod.GET, "/manifest.webmanifest", "/service-worker.js", "/js/mobile-app.js").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/manifest.webmanifest", "/service-worker.js").permitAll()
                        .requestMatchers(HttpMethod.POST, "/gyms/*/favorite", "/gyms/*/review", "/reviews/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/gyms", "/gyms/**", "/js/weekly-menu.js", "/js/program-accordion.js").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/gyms", "/gyms/**").permitAll()
                        .requestMatchers("/", "/login", "/register", "/register/google", "/js/account.js", "/js/vendor/**", "/css/**", "/images/**", "/exercises/**", "/js/anatomy.js", "/js/navigation.js", "/js/theme.js", "/js/language.js", "/users/**", "/trainers", "/trainers/*").permitAll()
                        .requestMatchers("/progress/**").hasAnyRole("MEMBER", "ADMIN")
                        .requestMatchers("/admin", "/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(login -> login.loginPage("/login").successHandler(navigation).failureHandler((request, response, exception) -> {
                    // A blocked account (right password) gets its own message with the support address.
                    if (exception instanceof org.springframework.security.authentication.LockedException)
                        response.sendRedirect(response.encodeRedirectURL(request.getContextPath() + "/login?blocked"));
                    else navigation.loginFailure(request, response);
                }).permitAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) -> navigation.beginAuthentication(request, response))
                        .accessDeniedHandler((request, response, exception) -> {
                            var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
                            boolean guest = authentication == null || !authentication.isAuthenticated() || authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken;
                            String path = request.getServletPath();
                            boolean loginRequired = path.matches("/(?:meal-plans|programs|training-sessions)(?:/.*)?") || path.equals("/suggest-gym") || path.matches("/gyms/[^/]+/(?:favorite|review)") || path.startsWith("/reviews/");
                            // Also send expired/absent-session form submissions to login; CSRF remains enforced for signed-in users.
                            if (guest && loginRequired) navigation.beginAuthentication(request, response);
                            else if (exception instanceof org.springframework.security.web.csrf.CsrfException && wantsPage(request))
                                expiredForm(request, response, guest, navigation);
                            else response.sendError(jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN);
                        }))
                .logout(logout -> logout.logoutUrl("/logout").logoutSuccessUrl("/").permitAll())
                .build();
    }

    /** A browser page load or form post, as opposed to fetch()/XHR, which should keep getting a plain 403. */
    static boolean wantsPage(jakarta.servlet.http.HttpServletRequest request) {
        if ("navigate".equals(request.getHeader("Sec-Fetch-Mode"))) return true;
        if (request.getHeader("X-Requested-With") != null || "cors".equals(request.getHeader("Sec-Fetch-Mode"))) return false;
        String accept = request.getHeader("Accept");
        return accept == null || accept.contains("text/html") || accept.contains("*/*");
    }

    /**
     * A form sent with a missing or stale CSRF token, e.g. a sign-in page restored by iOS from the home screen,
     * or autofill submitting the form twice. Instead of a 403 page: a signed-in user goes to the start page,
     * a guest gets a fresh sign-in page (with a new token) that says the session expired.
     */
    static void expiredForm(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response,
                            boolean guest, AuthReturnNavigation navigation) throws java.io.IOException {
        String target = "/";
        if (guest) {
            target = "/login?expired";
            String returnTo = request.getParameter("returnTo");
            String internal = returnTo == null || returnTo.isBlank() ? null : navigation.internal(returnTo, request);
            if (internal != null)
                target += "&returnTo=" + java.net.URLEncoder.encode(internal, java.nio.charset.StandardCharsets.UTF_8);
        }
        response.sendRedirect(response.encodeRedirectURL(request.getContextPath() + target));
    }

    @Bean
    public org.springframework.security.authentication.AuthenticationManager authenticationManager(org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
