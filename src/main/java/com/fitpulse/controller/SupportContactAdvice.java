package com.fitpulse.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** The support address from configuration (FITPULSE_SUPPORT_EMAIL), for mailto links in templates. */
@ControllerAdvice
public class SupportContactAdvice {
    private final String supportEmail;

    public SupportContactAdvice(@Value("${fitpulse.support.email:}") String supportEmail) {
        this.supportEmail = supportEmail.strip();
    }

    @ModelAttribute("supportEmail")
    public String supportEmail() {
        return supportEmail.isEmpty() ? null : supportEmail;
    }
}
