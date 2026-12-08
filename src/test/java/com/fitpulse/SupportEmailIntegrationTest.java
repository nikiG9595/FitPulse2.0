package com.fitpulse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The support address comes from configuration and is a mailto link on help, privacy and terms. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
class SupportEmailIntegrationTest {
    @Autowired MockMvc mvc;

    @Test void helpPrivacyAndTermsLinkToTheSupportEmail() throws Exception {
        for (String page : new String[]{"/support", "/privacy", "/terms"}) {
            String html = mvc.perform(get(page)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(html).as(page).contains("<a href=\"mailto:fitpulse.support.bg@gmail.com\">fitpulse.support.bg@gmail.com</a>");
        }
    }
}
