package com.fitpulse.controller;

import com.fitpulse.config.AuthReturnNavigation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
public class NavigationModelAdvice {
    private final AuthReturnNavigation navigation;

    public NavigationModelAdvice(AuthReturnNavigation navigation) {
        this.navigation = navigation;
    }

    // Absent in web-layer slice tests: then there is simply no dot.
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<com.fitpulse.service.AdminNotifications> notifications;

    /**
     * The admin red dot (bell, "Администрация" in the menu and in the profile) and the "Ново" counts per admin section:
     * new users, support messages, gym reviews and suggestions since the admin last opened that section. ADMIN only.
     * Both are lazy and computed once, after the controller, which may just have marked a section as seen.
     */
    @ModelAttribute
    public void adminNotifications(org.springframework.ui.Model model, org.springframework.security.core.Authentication authentication) {
        boolean admin = authentication != null && authentication.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        var counts = new AdminNewCounts(admin ? notifications.getIfAvailable() : null, admin ? authentication.getName() : null);
        model.addAttribute("adminNewCounts", counts);
        model.addAttribute("adminTaskIndicator", (java.util.function.BooleanSupplier) () -> counts.values().stream().anyMatch(n -> n > 0));
    }

    /** "Ново" counts by section name (USERS, MESSAGES, REVIEWS, SUGGESTIONS), loaded on first use in the template. */
    public static final class AdminNewCounts extends java.util.AbstractMap<String, Long> {
        private final com.fitpulse.service.AdminNotifications service;
        private final String username;
        private java.util.Map<String, Long> loaded;

        AdminNewCounts(com.fitpulse.service.AdminNotifications service, String username) {
            this.service = service;
            this.username = username;
        }

        @Override public java.util.Set<Entry<String, Long>> entrySet() {
            if (loaded == null) {
                loaded = new java.util.LinkedHashMap<>();
                if (service != null) service.newCounts(username).forEach((section, n) -> loaded.put(section.name(), n));
            }
            return loaded.entrySet();
        }
    }

    @ModelAttribute("loginToast")
    public Object loginToast(HttpServletRequest request) {
        var session=request.getSession(false);
        if(session==null)return null;
        Object value=session.getAttribute("FITPULSE_LOGIN_TOAST");
        session.removeAttribute("FITPULSE_LOGIN_TOAST");
        return value;
    }

    @ModelAttribute("showFitPulseBanner")
    public boolean showFitPulseBanner(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.equals("/") && !path.equals("/about") && !path.equals("/login") && !path.equals("/register");
    }

    @ModelAttribute("authReturnTo")
    public String returnTo(HttpServletRequest request) {
        if (request.getServletPath().equals("/login") || request.getServletPath().equals("/register"))
            return navigation.pending(request);
        String value = navigation.internal(request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString()), request);
        return value == null ? "/" : value;
    }
}
