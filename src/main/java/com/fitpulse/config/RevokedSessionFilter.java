package com.fitpulse.config;

import com.fitpulse.service.AccountLockouts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Ends the session of a blocked or deleted user at their next request: the session is invalidated
 * and the browser goes to the sign-in page with the "blocked" message. Not a bean on purpose
 * (SecurityConfig creates it), so web-layer slice tests do not pick it up.
 */
public class RevokedSessionFilter extends OncePerRequestFilter {
    private final AccountLockouts lockouts;

    public RevokedSessionFilter(AccountLockouts lockouts) {
        this.lockouts = lockouts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var session = request.getSession(false);
        if (session != null && authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            UUID userId = session.getAttribute(AccountLockouts.SESSION_USER_ID) instanceof UUID id ? id : null;
            if (userId == null) {
                // First request of this session: remember whose it is (usernames can change, IDs cannot).
                userId = lockouts.userId(authentication.getName()).orElse(null);
                if (userId != null) session.setAttribute(AccountLockouts.SESSION_USER_ID, userId);
            }
            if (userId != null && lockouts.isRevoked(userId)) {
                session.invalidate();
                SecurityContextHolder.clearContext();
                if (SecurityConfig.wantsPage(request)) {
                    response.sendRedirect(response.encodeRedirectURL(request.getContextPath() + "/login?blocked"));
                } else {
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                }
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
