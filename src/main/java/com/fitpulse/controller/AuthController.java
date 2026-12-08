package com.fitpulse.controller;

import com.fitpulse.exception.FitPulseException;
import com.fitpulse.config.LegalTerms;
import com.fitpulse.model.dto.RegisterRequest;
import com.fitpulse.service.UserService;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class AuthController {
    private final UserService userService;
    private final com.fitpulse.config.AuthReturnNavigation navigation;

    public AuthController(UserService userService, com.fitpulse.config.AuthReturnNavigation navigation) {
        this.userService = userService;
        this.navigation = navigation;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.security.authentication.AuthenticationManager authenticationManager;
    @GetMapping("/login")
    public String login(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, Model model) {
        // Never stored: a sign-in page restored from a cache would post a stale CSRF token.
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("authReturnTo", navigation.capture(request, response));
        return "auth/login";
    }

    @GetMapping("/register")
    public String register(Model model, jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("authReturnTo", navigation.capture(request, response));
        model.addAttribute("registerRequest", new RegisterRequest());
        return "auth/register";
    }

    @PostMapping("/register")
    public String doRegister(@Valid @ModelAttribute RegisterRequest registerRequest, BindingResult bindingResult, Model model, jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        String destination = navigation.capture(request, response);
        model.addAttribute("authReturnTo", destination);
        if (registerRequest.isTermsAccepted() && !LegalTerms.VERSION.equals(registerRequest.getTermsVersion())) {
            registerRequest.setTermsAccepted(false);
            bindingResult.rejectValue("termsAccepted", "legal.terms.changed");
        }
        if (bindingResult.hasErrors()) return "auth/register";
        try {
            userService.register(registerRequest);
            var authentication = authenticationManager.authenticate(
                    org.springframework.security.authentication.UsernamePasswordAuthenticationToken.unauthenticated(registerRequest.getUsername(), registerRequest.getPassword()));
            request.changeSessionId();
            var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            org.springframework.security.core.context.SecurityContextHolder.setContext(context);
            new org.springframework.security.web.context.HttpSessionSecurityContextRepository().saveContext(context, request, response);
            navigation.clear(request, response);
            request.getSession().removeAttribute("FITPULSE_LOGIN_TOAST");
            if(userService.consumeFirstLogin()) request.getSession().setAttribute("FITPULSE_NEW_USER", true);
            return "redirect:/profile";
        } catch (FitPulseException e) {
            model.addAttribute("globalError", e.getMessage());
            return "auth/register";
        }
    }

    @ModelAttribute("termsVersion")
    String termsVersion() {
        return LegalTerms.VERSION;
    }
}
