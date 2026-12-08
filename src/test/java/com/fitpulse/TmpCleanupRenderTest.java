package com.fitpulse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitpulse.model.entity.*;
import com.fitpulse.model.enums.*;
import com.fitpulse.repository.*;
import com.fitpulse.service.PersonalDataService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** TEMPORARY (cleanup check): renders the main pages to HTML for before/after screenshots. Not committed. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@Transactional
class TmpCleanupRenderTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired PersonalDataService data;
    @Autowired ObjectMapper mapper;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;

    @Test void render() throws Exception {
        Path out = Path.of(System.getProperty("render.out"));
        Files.createDirectories(out);
        var account = new User();
        account.setUsername("cleanupcheck");
        account.setEmail("cleanupcheck@example.com");
        account.setPassword(passwords.encode("password123"));
        account.setRole(UserRole.ADMIN);
        account.setDisplayName("Тестов потребител");
        account.setSex("MALE");
        account.setBirthDate(LocalDate.of(1995, 5, 12));
        account.setHeight(new BigDecimal("180"));
        users.saveAndFlush(account);
        data.saveWeight(account, new BigDecimal("80"));

        try (var in = getClass().getResourceAsStream("/content/foods.json")) {
            for (var node : mapper.readTree(in)) {
                try { em.persist(mapper.treeToValue(node, Food.class)); } catch (Exception ignored) { }
            }
        }
        try (var in = getClass().getResourceAsStream("/content/exercises.json")) {
            for (var node : mapper.readTree(in)) {
                try { em.persist(mapper.treeToValue(node, Exercise.class)); } catch (Exception ignored) { }
            }
        }
        var program = new ProgramTemplate();
        program.setName("Старт у дома 3 дни");
        program.setDescription("Основни движения за изграждане на навик.");
        program.setGoal(FitnessGoal.GENERAL);
        program.setExperience(ExperienceLevel.BEGINNER);
        program.setLocation(TrainingLocation.HOME);
        program.setTrainingDays(3);
        em.persist(program);

        var meal = new MealPlanTemplate();
        meal.setName("Хранителен режим за отслабване");
        meal.setDescription("Разнообразен седемдневен демонстрационен план.");
        meal.setGoal(FitnessGoal.FAT_LOSS);
        meal.setMeals("Пример");
        meal.setDisclaimer("Пример");
        meal.setDemoCode("fat-loss");
        String menu;
        try (var in = getClass().getResourceAsStream("/content/menus/fat-loss.json")) { menu = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        meal.setWeeklyMenu(menu);
        em.persist(meal);

        var personal = new UserMealPlan();
        personal.setName(meal.getName());
        personal.setUser(account);
        personal.setMeals("Пример");
        personal.setWeeklyMenu(menu);
        personal.setSourceTemplate(meal);
        em.persist(personal);
        em.flush();

        var admin = user(account.getUsername()).roles("ADMIN", "MEMBER");
        String copyUrl = mvc.perform(post("/programs/{id}/copy", program.getId()).with(csrf()).with(admin))
                .andReturn().getResponse().getRedirectedUrl();

        var pages = new LinkedHashMap<String, String>();
        pages.put("guest-home", "/");
        pages.put("home", "/");
        pages.put("dashboard", "/dashboard");
        pages.put("programs", "/programs");
        pages.put("program", "/programs/" + program.getId());
        pages.put("programs-my", "/programs/my");
        if (copyUrl != null) pages.put("program-copy", copyUrl);
        pages.put("exercises", "/exercises");
        pages.put("meal-plans", "/meal-plans");
        pages.put("meal-plan", "/meal-plans/" + meal.getId());
        pages.put("meal-plans-my", "/meal-plans/my");
        pages.put("meal-personal", "/meal-plans/my/" + personal.getId());
        pages.put("substitutions", "/meal-plans/my/" + personal.getId() + "/substitutions?day=1&meal=0&item=0");
        pages.put("meal-replacements", "/meal-plans/my/" + personal.getId() + "/meal-replacements?day=1&meal=0");
        pages.put("intake", "/meal-plans/intake");
        pages.put("progress", "/progress");
        pages.put("profile", "/profile");
        pages.put("profile-edit", "/profile/edit");
        pages.put("support", "/support");
        pages.put("admin", "/admin");
        pages.put("admin-gyms", "/admin/gyms");
        pages.put("admin-messages", "/admin/messages");
        pages.put("admin-users", "/admin/users");
        for (var e : pages.entrySet()) {
            var req = get(e.getValue());
            if (!e.getKey().equals("guest-home")) req = req.with(admin);
            var res = mvc.perform(req).andReturn().getResponse();
            System.out.println("RENDER " + e.getKey() + " " + e.getValue() + " -> " + res.getStatus());
            if (res.getStatus() == 200) Files.writeString(out.resolve(e.getKey() + ".html"), res.getContentAsString(StandardCharsets.UTF_8));
        }
    }
}
