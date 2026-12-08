package com.fitpulse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitpulse.model.dto.*;
import com.fitpulse.model.dto.progress.ProgressFormRequest;
import com.fitpulse.model.entity.*;
import com.fitpulse.model.enums.*;
import com.fitpulse.repository.*;
import com.fitpulse.service.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@Transactional
class UiSimplificationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired PersonalDataService data;
    @Autowired ProgressService progress;
    @Autowired WellnessService wellness;
    @Autowired ProgressRecordRepository records;
    @Autowired MealPlanTemplateRepository meals;
    @Autowired UserMealPlanRepository personalMeals;
    @Autowired FoodRepository foods;
    @Autowired BodyMeasurementRepository bodyMeasurements;
    @Autowired ObjectMapper mapper;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    User account;

    @BeforeEach void setup(){
        account=new User();account.setUsername("ui"+UUID.randomUUID().toString().substring(0,12));
        account.setEmail(account.getUsername()+"@example.com");account.setPassword(passwords.encode("password123"));
        account.setRole(UserRole.MEMBER);users.saveAndFlush(account);
        SecurityContextHolder.clearContext();
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void authenticate(){SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(account.getUsername(),null,List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_MEMBER"))));}
    void completeProfile(){account.setSex("MALE");account.setBirthDate(LocalDate.of(1995,5,12));account.setHeight(new BigDecimal("180"));users.saveAndFlush(account);data.saveWeight(account,new BigDecimal("80"));}
    MealPlanTemplate template() throws Exception {
        Food food=new Food();food.setCode("test"+UUID.randomUUID().toString().substring(0,8));food.setName(food.getCode());food.setState("готов");food.setCategory("Тест");food.setProtein(new BigDecimal("20"));food.setFat(new BigDecimal("10"));food.setCarbs(new BigDecimal("40"));foods.saveAndFlush(food);
        var ingredient=new WeeklyMenu.Ingredient(food.getName(),150,"готов",20,10,40,food.getCode());
        var meal=new WeeklyMenu.Meal("Обяд","Тестово ястие",List.of(ingredient),"Приготви.","");
        var days=java.util.stream.IntStream.range(0,7).mapToObj(i->new WeeklyMenu.Day("Ден "+(i+1),Collections.nCopies(5,meal))).toList();
        MealPlanTemplate t=new MealPlanTemplate();t.setName("Оригинален режим");t.setDescription("Описание");t.setGoal(FitnessGoal.MUSCLE);t.setMeals("Меню");t.setDisclaimer("Пример");t.setWeeklyMenu(mapper.writeValueAsString(new WeeklyMenu("FitPulse","",days)));return meals.saveAndFlush(t);
    }

    @Test void dailyIntakeKeepsMarksScopedAndPreservesTheConsumedPortion() throws Exception {
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Europe/Sofia"));
        var days = java.util.stream.IntStream.rangeClosed(1, 7).mapToObj(day ->
                new WeeklyMenu.Day("Day " + day, List.of(new WeeklyMenu.Meal("Breakfast", "Recipe " + day,
                        List.of(new WeeklyMenu.Ingredient("Oats", day * 100, "raw", 20, 10, 40, "oats")),
                        "", "", "oats")))).toList();
        var oldPlan = new UserMealPlan();
        oldPlan.setName("Alternate plan");
        oldPlan.setUser(account);
        oldPlan.setMeals("Weekly meals");
        oldPlan.setWeeklyMenu(mapper.writeValueAsString(new WeeklyMenu("", "", days)));
        entityManager.persist(oldPlan);
        var activePlan = new UserMealPlan();
        activePlan.setName("Personal plan");
        activePlan.setUser(account);
        activePlan.setMeals("Weekly meals");
        activePlan.setWeeklyMenu(oldPlan.getWeeklyMenu());
        entityManager.persist(activePlan);
        authenticate();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> wellness.copyMeal(-1L, null))
                .isInstanceOf(com.fitpulse.exception.FitPulseException.class)
                .hasMessageContaining("Вече имаш активен хранителен режим");
        var member = user(account.getUsername()).roles("MEMBER");
        String card = mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(card).contains("Recipe " + today.getDayOfWeek().getValue()).doesNotContain("checked=\"checked\"");
        assertThat(card).contains("id=\"fp-intake-keep\"", "/meal-plans/my/" + oldPlan.getId() + "/remove",
                "/meal-plans/my/" + activePlan.getId() + "/remove", "id=\"fp-intake-calendar\"")
                .doesNotContain("data-intake-history");
        var revision = java.util.regex.Pattern.compile("name=\"revision\" value=\"([0-9a-f]{64})\"").matcher(card);
        assertThat(revision.find()).isTrue();
        String hash = revision.group(1);
        java.util.function.Supplier<org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder> mark = () -> post("/meal-plans/intake/meal").param("planId", activePlan.getId().toString())
                .param("date", today.toString()).param("index", "0").param("revision", hash);
        // Without a CSRF token nothing is marked: fetch() gets a 403, a plain form post goes back to the start page.
        mvc.perform(mark.get().with(member).header("Sec-Fetch-Mode", "cors")).andExpect(status().isForbidden());
        mvc.perform(mark.get().with(member)).andExpect(redirectedUrl("/"));
        mvc.perform(post("/meal-plans/intake/meal").with(member).with(csrf())
                .param("planId", activePlan.getId().toString()).param("date", today.minusDays(1).toString())
                .param("index", "0").param("revision", hash).param("eaten", "true")).andExpect(status().isConflict());
        mvc.perform(post("/meal-plans/intake/meal").with(member).with(csrf())
                .param("planId", activePlan.getId().toString()).param("date", today.toString())
                .param("index", "0").param("revision", hash).param("eaten", "true")).andExpect(status().isNoContent());
        var other = new User();
        other.setUsername("intake" + UUID.randomUUID().toString().substring(0, 12));
        other.setEmail(other.getUsername() + "@example.com");
        other.setPassword(account.getPassword());
        other.setRole(UserRole.MEMBER);
        users.saveAndFlush(other);
        mvc.perform(post("/meal-plans/intake/meal").with(user(other.getUsername()).roles("MEMBER")).with(csrf())
                .param("planId", activePlan.getId().toString()).param("date", today.toString())
                .param("index", "0").param("revision", hash)).andExpect(status().isConflict());
        mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("checked=\"checked\"")));
        mvc.perform(mark.get().with(member).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("checked=\"checked\""))));
        mvc.perform(post("/meal-plans/intake/meal").with(member).with(csrf())
                .param("planId", activePlan.getId().toString()).param("date", today.toString())
                .param("index", "0").param("revision", hash).param("eaten", "true")).andExpect(status().isNoContent());
        int grams = today.getDayOfWeek().getValue() * 100;
        activePlan.setWeeklyMenu(activePlan.getWeeklyMenu().replace("\"grams\":" + grams + ".0", "\"grams\":" + (grams + 50) + ".0"));
        entityManager.flush();
        mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("fp-intake-note")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("checked=\"checked\"")));
        mvc.perform(post("/meal-plans/intake/plan").with(member).with(csrf()).param("planId", oldPlan.getId().toString()))
                .andExpect(status().isNoContent());
        entityManager.clear();
        mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("fp-intake-note"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("data-intake-history"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("id=\"fp-intake-keep\""))));
        mvc.perform(get("/meal-plans/intake").with(member).param("date", today.toString())
                .param("historyPlan", activePlan.getId().toString())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("checked=\"checked\"")));
        mvc.perform(post("/meal-plans/intake/meal").with(member).with(csrf())
                .param("planId", oldPlan.getId().toString()).param("date", today.plusDays(1).toString())
                .param("index", "0").param("revision", hash).param("eaten", "true")).andExpect(status().isConflict());
        mvc.perform(post("/meal-plans/my/{id}/remove", oldPlan.getId()).with(member).with(csrf()))
                .andExpect(redirectedUrl("/meal-plans/my"));
        mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("fp-intake-empty")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("fp-intake-energy")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("data-intake-history"))));
    }


    @Test void replacementsPreviewAndPersistWithDateScopeHistoryAndShopping() throws Exception {
        LocalDate date = MealPlanHistory.today();
        int day = date.getDayOfWeek().getValue();
        var protein = replacementFood("Test chicken", "Месо и риба", 20, 3, 0, 150);
        var turkey = replacementFood("Test turkey", "Месо и риба", 25, 3, 0, 120);
        replacementFood("Test tofu", "Бобови и соя", 18, 3, 1, 165);
        var rice = replacementFood("Test rice", "Зърнени и нишестени", 6, 1, 70, 70);
        var bulgur = replacementFood("Test bulgur", "Зърнени и нишестени", 7, 1, 77, 64);
        var oil = replacementFood("Test oil", "Мазнини", 0, 100, 0, 15);
        var otherOil = replacementFood("Test spread", "Мазнини", 0, 82, 0, 18);
        var original = new WeeklyMenu.Meal("Обяд", "Test lunch", List.of(protein, rice, oil), "", "", null);
        var alternative = new WeeklyMenu.Meal("Обяд", "Test alternative lunch", List.of(turkey, bulgur, otherOil), "", "", null);
        var originalWeek = new WeeklyMenu("Test", "", Collections.nCopies(7, new WeeklyMenu.Day("Test day", List.of(original))));
        var alternativeTemplate = template();
        alternativeTemplate.setWeeklyMenu(mapper.writeValueAsString(new WeeklyMenu("Test", "",
                Collections.nCopies(7, new WeeklyMenu.Day("Test day", List.of(original, alternative, original))))));
        meals.saveAndFlush(alternativeTemplate);
        var plan = new UserMealPlan();
        plan.setUser(account);
        plan.setName("Test replacements");
        plan.setGoal(FitnessGoal.MUSCLE);
        plan.setMeals("Test lunch");
        plan.setWeeklyMenu(mapper.writeValueAsString(originalWeek));
        plan.rememberOriginalMenu();
        personalMeals.saveAndFlush(plan);
        long id = plan.getId();
        entityManager.createNativeQuery("update user_meal_plans set created_at = :date where id = :id")
                .setParameter("date", date.minusWeeks(2).atStartOfDay()).setParameter("id", id).executeUpdate();
        entityManager.clear();

        var member = user(account.getUsername()).roles("MEMBER");
        String base = "/meal-plans/my/" + id;
        String product = base + "/substitutions";
        mvc.perform(get(base).with(member)).andExpect(status().isOk());
        String preview = replacementPreview(product, date, 0, "Test turkey", false);
        assertThat(preview).contains("Test chicken", "Test turkey", "replacement-comparison", "value=\"DAY\"", "value=\"PLAN\"",
                "replacement-macros", "replacement-day", "replacement-more");
        String productToken = replacementField(preview, "token");
        assertThat(replacementPreview(product, date, 1, "Test bulgur", true)).contains("Test bulgur");
        assertThat(replacementPreview(product, date, 2, "Test spread", true)).contains("Test spread");
        assertThat(replacementPreview(base + "/meal-replacements", date, null, "Test alternative lunch", true))
                .contains("Test alternative lunch", "Test spread");
        var vegetarian = personalMeals.findById(id).orElseThrow();
        alternativeTemplate = meals.findById(alternativeTemplate.getId()).orElseThrow();
        alternativeTemplate.setName("Vegetarian test plan");
        vegetarian.setSourceTemplate(alternativeTemplate);
        entityManager.flush();
        assertThat(replacementPreview(product, date, 0, "Test turkey", true)).doesNotContain("data-replacement-confirm");
        assertThat(replacementPreview(base + "/meal-replacements", date, null, "Test alternative lunch", true))
                .doesNotContain("data-replacement-confirm");
        assertThat(replacementPreview(product, date, 0, "Test tofu", true)).contains("data-replacement-confirm");
        vegetarian.setDietStyle("vegan");
        entityManager.flush();
        assertThat(replacementPreview(product, date, 0, "Test tofu", true)).contains("data-replacement-confirm");
        assertThat(replacementPreview(product, date, 0, "Test turkey", true)).doesNotContain("data-replacement-confirm");
        vegetarian.setDietStyle("low-carb");
        entityManager.flush();
        assertThat(replacementPreview(product, date, 1, "Test bulgur", true)).contains("data-replacement-confirm");
        vegetarian.setDietStyle(null);
        vegetarian.setSourceTemplate(null);
        entityManager.flush();

        var foreign = new User();
        foreign.setUsername(account.getUsername() + "other");
        foreign.setEmail(foreign.getUsername() + "@example.com");
        foreign.setPassword(account.getPassword());
        foreign.setRole(UserRole.MEMBER);
        users.saveAndFlush(foreign);
        mvc.perform(get(product).with(user(foreign.getUsername()).roles("MEMBER"))
                .param("date", date.toString()).param("meal", "0").param("item", "0")).andExpect(status().isNotFound());
        mvc.perform(post(product).with(user(foreign.getUsername()).roles("MEMBER")).with(csrf())
                .param("date", date.toString()).param("meal", "0").param("item", "0").param("scope", "DAY")
                .param("code", turkey.foodCode()).param("token", productToken)).andExpect(status().isNotFound());

        String originalCard = read(mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk()));
        String revision = replacementField(originalCard, "revision");
        mvc.perform(post("/meal-plans/intake/meal").with(member).with(csrf()).param("planId", String.valueOf(id))
                .param("date", date.toString()).param("index", "0").param("revision", revision).param("eaten", "true"))
                .andExpect(status().isNoContent());
        mvc.perform(post(product).with(member).with(csrf()).param("date", date.toString()).param("meal", "0").param("item", "0")
                .param("scope", "DAY").param("code", turkey.foodCode()).param("token", productToken)).andExpect(status().isConflict());
        mvc.perform(post("/meal-plans/intake/meal").with(member).with(csrf()).param("planId", String.valueOf(id))
                .param("date", date.toString()).param("index", "0").param("revision", revision)).andExpect(status().isNoContent());

        confirmReplacement(product, date, 0, "DAY", turkey.foodCode(), productToken);
        entityManager.flush();
        entityManager.clear();
        String current = read(mvc.perform(get("/meal-plans/intake").with(member)).andExpect(status().isOk()));
        assertThat(current).contains("Test turkey", "data-replacement-link").doesNotContain("Test chicken", "checked=\"checked\"");
        assertThat(replacementField(current, "revision")).isNotEqualTo(revision);
        var override = entityManager.find(PersonalMealOverride.class, new PersonalMealOverride.Key(id, date, 0));
        var adapted = mapper.readValue(override.getMealJson(), WeeklyMenu.Meal.class);
        assertThat(adapted.ingredients().getFirst().grams()).isBetween(110.0, 130.0);
        assertThat(Math.abs(adapted.getCalories() - original.getCalories())).isLessThanOrEqualTo(Math.round(original.getCalories() * .05));
        assertThat(shoppingContents(base, day, date)).contains("Test turkey").doesNotContain("Test chicken");
        assertThat(shoppingContents(base, day, date.plusWeeks(1))).contains("Test chicken").doesNotContain("Test turkey");

        String recurringCarb = replacementPreview(product, date, 1, "Test bulgur", true);
        assertThat(recurringCarb).contains("replacement-recurring");
        var carbToken = java.util.regex.Pattern.compile("value=\"" + bulgur.foodCode()
                + "\"[^>]*>\\s*<input[^>]*name=\"token\" value=\"([^\"]+)\"").matcher(recurringCarb);
        assertThat(carbToken.find()).isTrue();
        confirmReplacement(product, date, 1, "PLAN", bulgur.foodCode(), carbToken.group(1));
        assertThat(shoppingContents(base, day, date)).contains("Test turkey", "Test bulgur").doesNotContain("Test chicken");
        assertThat(shoppingContents(base, day, date.plusWeeks(1))).contains("Test chicken", "Test bulgur").doesNotContain("Test turkey");

        String restore = replacementPreview(product, date, 0, "unmatched", true);
        confirmReplacement(product, date, 0, "DAY", "original", replacementField(restore, "token"));
        assertThat(shoppingContents(base, day, date)).contains("Test chicken").doesNotContain("Test turkey");

        String wholeRoute = base + "/meal-replacements";
        String whole = replacementPreview(wholeRoute, date, null, "Test alternative lunch", true);
        confirmReplacement(wholeRoute, date, null, "PLAN", lastReplacementField(whole, "code"), lastReplacementField(whole, "token"));
        entityManager.flush();
        entityManager.clear();
        assertThat(shoppingContents(base, day, date.plusWeeks(1))).contains("Test turkey", "Test bulgur", "Test spread");
        assertThat(shoppingContents(base, day, date.minusWeeks(1))).contains("Test chicken").doesNotContain("Test turkey");
        assertThat(read(mvc.perform(get("/meal-plans/intake").with(member).param("date", date.minusWeeks(1).toString()))
                .andExpect(status().isOk()))).contains("Test chicken").doesNotContain("Test turkey");
        assertThat(replacementPreview(product, date.minusWeeks(1), 0, "Test turkey", true))
                .contains("value=\"DAY\"").doesNotContain("value=\"PLAN\"");

        String restoreMeal = replacementPreview(wholeRoute, date, null, "unmatched", true);
        confirmReplacement(wholeRoute, date, null, "PLAN", "original", replacementField(restoreMeal, "token"));
        assertThat(shoppingContents(base, day, date.plusWeeks(1))).contains("Test chicken").doesNotContain("Test turkey");
    }

    @Test void excludedFoodIsSwappedInTheActivePlanAndKeptOutOfManualReplacements() throws Exception {
        var chicken = replacementFood("Test chicken", "Месо и риба", 20, 3, 0, 150);
        var turkey = replacementFood("Test turkey", "Месо и риба", 25, 3, 0, 120);
        var rice = replacementFood("Test rice", "Зърнени и нишестени", 6, 1, 70, 70);
        var oil = replacementFood("Test oil", "Мазнини", 0, 100, 0, 15);
        var lunch = new WeeklyMenu.Meal("Обяд", "Test lunch", List.of(chicken, rice, oil), "", "", null);
        var plan = new UserMealPlan();
        plan.setUser(account);
        plan.setName("Test exclusions");
        plan.setGoal(FitnessGoal.MUSCLE);
        plan.setMeals("Test lunch");
        plan.setWeeklyMenu(mapper.writeValueAsString(new WeeklyMenu("Test", "",
                Collections.nCopies(7, new WeeklyMenu.Day("Test day", List.of(lunch))))));
        plan.rememberOriginalMenu();
        personalMeals.saveAndFlush(plan);
        entityManager.clear();

        var member = user(account.getUsername()).roles("MEMBER");
        mvc.perform(get("/profile/foods").with(member)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Test chicken")));
        mvc.perform(post("/profile/foods").with(member).with(csrf()).param("food", chicken.foodCode()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("exclusionChanged", 7));
        entityManager.flush();
        entityManager.clear();

        var saved = personalMeals.findById(plan.getId()).orElseThrow();
        assertThat(saved.getWeeklyMenu()).doesNotContain(chicken.foodCode()).contains(turkey.foodCode());
        assertThat(saved.getOriginalWeeklyMenu()).contains(chicken.foodCode());
        // The excluded food is no longer offered when replacing the turkey by hand.
        String preview = mvc.perform(get("/meal-plans/my/" + plan.getId() + "/substitutions").with(member)
                        .param("date", MealPlanHistory.today().toString()).param("meal", "0").param("item", "0"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).doesNotContain("Test chicken");

        // Unticking keeps the swap; the list is simply empty again.
        mvc.perform(post("/profile/foods").with(member).with(csrf()))
                .andExpect(flash().attribute("exclusionChanged", 0));
        entityManager.flush();
        entityManager.clear();
        assertThat(personalMeals.findById(plan.getId()).orElseThrow().getWeeklyMenu()).contains(turkey.foodCode());
    }

    private WeeklyMenu.Ingredient replacementFood(String name, String category, int protein, int fat, int carbs, int grams) {
        var food = new Food();
        food.setCode("swap-" + UUID.randomUUID());
        food.setName(name);
        food.setCategory(category);
        food.setState("сурово");
        food.setProtein(BigDecimal.valueOf(protein));
        food.setFat(BigDecimal.valueOf(fat));
        food.setCarbs(BigDecimal.valueOf(carbs));
        foods.saveAndFlush(food);
        return new WeeklyMenu.Ingredient(name, grams, food.getState(), protein, fat, carbs, food.getCode());
    }

    private String replacementPreview(String route, LocalDate date, Integer item, String query, boolean fragment) throws Exception {
        var request = get(route).with(user(account.getUsername()).roles("MEMBER")).param("date", date.toString())
                .param("meal", "0").param("q", query).param("fragment", String.valueOf(fragment));
        if (item != null) request.param("item", item.toString());
        return read(mvc.perform(request).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store")));
    }

    private void confirmReplacement(String route, LocalDate date, Integer item, String scope, String code, String token) throws Exception {
        var request = post(route).with(user(account.getUsername()).roles("MEMBER")).with(csrf())
                .param("date", date.toString()).param("meal", "0").param("fragment", "true")
                .param("scope", scope).param("code", code).param("token", token);
        if (item != null) request.param("item", item.toString());
        mvc.perform(request).andExpect(status().isNoContent());
    }

    private String shoppingContents(String route, int day, LocalDate date) throws Exception {
        return read(mvc.perform(get(route + "/shopping").with(user(account.getUsername()).roles("MEMBER"))
                .param("days", String.valueOf(day)).param("from", date.toString())).andExpect(status().isOk()));
    }

    private static String replacementField(String html, String field) {
        var matcher = java.util.regex.Pattern.compile("name=\"" + field + "\" value=\"([^\"]+)\"").matcher(html);
        assertThat(matcher.find()).as(field + " field").isTrue();
        return matcher.group(1);
    }

    private static String lastReplacementField(String html, String field) {
        return java.util.regex.Pattern.compile("name=\"" + field + "\" value=\"([^\"]+)\"").matcher(html).results()
                .reduce((first, last) -> last).orElseThrow().group(1);
    }

    private static String read(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test void mobileDashboardAndInstallAssetsUseExistingAuthenticatedRoutes() throws Exception {
        String guest = mvc.perform(get("/")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(guest).containsOnlyOnce("data-install-fitpulse").containsOnlyOnce("id=\"fp-install-dialog\"")
                .contains("href=\"/manifest.webmanifest\"", "href=\"/images/pwa/apple-touch-icon.png\"")
                .doesNotContain("data-mobile-tab", "data-progress-url");
        String member = mvc.perform(get("/").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(member).containsOnlyOnce("data-install-fitpulse").containsOnlyOnce("id=\"fp-install-dialog\"")
                .contains("href=\"/programs/my\" data-mobile-tab=\"training\"", "href=\"/meal-plans/my\" data-mobile-tab=\"nutrition\"",
                        "href=\"/progress\" data-mobile-tab=\"progress\"", "class=\"fp-today\"", "data-intake-everywhere", account.getUsername(), "data-progress-url=\"/progress/data?period=90\"",
                "data-mobile-tab=\"training\"", "data-mobile-tab=\"nutrition\"");
        // The "Цел" filter replaces the "Отслабване / Мускулна маса" tabs; places use one name everywhere.
        String programsPage = mvc.perform(get("/programs").param("goal", "FAT_LOSS").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(programsPage).doesNotContain("fp-goal-shortcuts", "data-program-goal", "В зала", "Моите тренировъчни програми")
                .contains("<option value=\"FAT_LOSS\" selected=\"selected\"", ">У дома<", ">Във фитнес<", ">Навън<", ">Моите програми<")
                .contains("class=\"program-navigator-card\"", "Избери мускулна група", "class=\"fp-program-list\"").doesNotContain("fp-program-cover", "library-card");
        String mealPlansPage = mvc.perform(get("/meal-plans").param("goal", "MUSCLE").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(mealPlansPage).doesNotContain("fp-goal-shortcuts");
        String profilePage = mvc.perform(get("/profile").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(profilePage).doesNotContain("data-mobile-setting", "href=\"/profile/edit#google-link\"")
                .containsOnlyOnce("href=\"/profile/foods\"").contains("href=\"/profile/edit#account-settings\"", "Моят прогрес", "Тренировки този месец",
                        "Моят план", "Активна програма", "Любими", "Настройки", "href=\"/terms\"", "href=\"/privacy\"", "href=\"/cookies\"", "href=\"/support\"");
        assertThat(profilePage.substring(profilePage.indexOf("<main"), profilePage.indexOf("</main>"))).doesNotContain("href=\"/exercises\"", "href=\"/admin\"");
        assertThat(mvc.perform(get("/profile/edit").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("id=\"account-settings\"", "id=\"password-settings\"");
        mvc.perform(get("/manifest.webmanifest")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/manifest+json"))
                .andExpect(jsonPath("$.display").value("standalone"));
        mvc.perform(get("/service-worker.js")).andExpect(status().isOk());
        mvc.perform(get("/css/fitpulse-modern.css")).andExpect(status().isOk());
        mvc.perform(get("/css/fonts/manrope-cyrillic.woff2")).andExpect(status().isOk());
        mvc.perform(get("/images/pwa/icon-512.png")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("image/png"));
        mvc.perform(get("/progress/data")).andExpect(status().is3xxRedirection());
    }

    @Test void outdoorProgramsAreLabelledAndFilterableInTheLibrary() throws Exception {
        var program = new ProgramTemplate();
        program.setName("От 0 до 5 км бягане 8 седмици");
        program.setDescription("Постепенен преход от ходене към бягане.");
        program.setGoal(FitnessGoal.ENDURANCE);
        program.setExperience(ExperienceLevel.BEGINNER);
        program.setLocation(TrainingLocation.OUTDOOR);
        program.setTrainingDays(4);
        entityManager.persist(program);
        assertThat(program.getPlaceLabel()).isEqualTo("Навън");
        String library = mvc.perform(get("/programs").param("location", "OUTDOOR").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(library).contains("data-value=\"OUTDOOR\" aria-pressed=\"true\"", "От 0 до 5 км бягане 8 седмици", ">Навън<");
        String english = mvc.perform(get("/programs").cookie(new jakarta.servlet.http.Cookie("fitpulse-language", "en"))
                        .with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(english).contains("Couch to 5K in 8 Weeks", "Outdoors");
    }

    @Test void languageCookieSelectsEnglishWithoutTranslatingProfileContent() throws Exception {
        var english = new jakarta.servlet.http.Cookie("fitpulse-language", "en");
        String home = mvc.perform(get("/")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(home).contains("lang=\"bg\"", "Започни безплатно", ">EN</button>");

        String about = mvc.perform(get("/about").cookie(english))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(about).contains("lang=\"en\"", "<h1>About FitPulse</h1>", "Personalized nutrition", ">BG</button>");

        String registration = mvc.perform(post("/register").cookie(english).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(registration).contains("Username is required.");

        account.setDisplayName("Потребител на FitPulse");
        users.saveAndFlush(account);
        String profile = mvc.perform(get("/profile").cookie(english).with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(profile).contains("lang=\"en\"", "Edit your profile", account.getDisplayName());

        for (String path : List.of("/gyms", "/exercises", "/programs", "/meal-plans", "/progress", "/admin")) {
            String html = mvc.perform(get(path).cookie(english).with(user(account.getUsername()).roles("ADMIN")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(html).contains("lang=\"en\"", ">BG</button>");
        }

        var program = new ProgramTemplate();
        program.setName("Старт у дома 3 дни");
        program.setDescription("Основни движения за изграждане на навик.");
        program.setGoal(FitnessGoal.GENERAL);
        program.setExperience(ExperienceLevel.BEGINNER);
        program.setLocation(TrainingLocation.HOME);
        program.setTrainingDays(3);
        entityManager.persist(program);

        try (var library = getClass().getResourceAsStream("/content/exercises.json")) {
            for (var exercise : mapper.readTree(library)) {
                if ("glute-bridge".equals(exercise.path("code").asText())) {
                    entityManager.persist(mapper.treeToValue(exercise, Exercise.class));
                    break;
                }
            }
        }
        String workout = mvc.perform(get("/programs/{id}", program.getId()).cookie(english)
                        .with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(workout).contains("Home Starter", "Chair squat", "Leave 2–3 reps in reserve");
        assertThat(workout).containsPattern("<details class=\"exercise-detail program-exercise-card\">\\s*<summary><h4>Glute bridge</h4></summary>")
                .containsPattern("<details class=\"program-exercise exercise-video-disclosure\">\\s*<summary>How to perform it\\?</summary>")
                .containsPattern("(?s)<details class=\"program-exercise exercise-video-disclosure\">(?:(?!</details>|<iframe).)*</details>"
                        + "\\s*<section class=\"exercise-video\">\\s*<details class=\"exercise-video-disclosure\">")
                .contains("glute-bridge-start.webp", "glute-bridge-finish.webp", "Starting position", "End position")
                .doesNotContain("chair-squat-start.webp");
        mvc.perform(get("/images/exercises/glute-bridge-start.webp")).andExpect(status().isOk());
        String copyUrl = mvc.perform(post("/programs/{id}/copy", program.getId()).with(csrf())
                        .with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        String copy = mvc.perform(get(copyUrl).with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(copy).containsPattern("<details class=\"exercise-detail program-exercise-card\">\\s*<summary><h4>Глутеус мост</h4></summary>")
                .contains("glute-bridge-start.webp", "Начална позиция");
        assertThat(program.getName()).isEqualTo("Старт у дома 3 дни");

        var meal = new MealPlanTemplate();
        meal.setName("Хранителен режим за отслабване");
        meal.setDescription("Разнообразен седемдневен демонстрационен план с конкретни количества, приготвяне и ориентировъчни хранителни стойности.");
        meal.setGoal(FitnessGoal.FAT_LOSS);
        meal.setMeals("Пример");
        meal.setDisclaimer("Пример");
        meal.setDemoCode("fat-loss");
        try (var menu = getClass().getResourceAsStream("/content/menus/fat-loss.json")) {
            meal.setWeeklyMenu(new String(menu.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        entityManager.persist(meal);

        String nutrition = mvc.perform(get("/meal-plans/{id}", meal.getId()).cookie(english)
                        .with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(nutrition).contains("Weight Loss Meal Plan", "Skyr with apple, oats and flaxseed",
                "Mix the oats into the dairy base");
    }

    @Test void sharedThemeLoadsBeforeStylesAndIsAvailableToGuestsAndMembers() throws Exception {
        mvc.perform(get("/js/theme.js")).andExpect(status().isOk());

        for (String path : List.of("/", "/about", "/login", "/register")) {
            String html = mvc.perform(get(path)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(html).containsPattern("(?s)<script src=\"/js/theme.js\"></script>.*<link rel=\"stylesheet\"")
                    .containsOnlyOnce("data-theme-toggle");
        }

        String profile = mvc.perform(get("/profile").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(profile).contains("src=\"/js/theme.js\"").containsOnlyOnce("data-theme-toggle");
    }

    @Test void homeAndAboutOfferTheExpectedLinksForGuestsAndMembers() throws Exception {
        var guestHome = mvc.perform(get("/")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(guestHome).contains("href=\"/register?returnTo=", "href=\"/support\"", "<h1 id=\"landing-title\">Тренировки и хранене, нагласени за теб</h1>")
                .containsOnlyOnce("<h1");

        var memberHome = mvc.perform(get("/").with(user(account.getUsername()).roles("MEMBER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(memberHome).contains("class=\"fp-today\"", "href=\"/meal-plans/my\"").doesNotContain("href=\"/register", "fp-landing");

        var about = mvc.perform(get("/about")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(about).contains("href=\"/about\">За FitPulse", "Персонализирано хранене", "Тренировъчни програми",
                "Библиотека с упражнения", "Личен прогрес", "Каталог с фитнес зали").doesNotContain("href=\"/suggest-gym");

        var gyms = mvc.perform(get("/gyms")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(gyms).doesNotContain("href=\"/suggest-gym");
    }

    @Test void gymCatalogLinksToGymDetailsAndTheExactMapsPlaceIsOnTheDetailsPage() throws Exception {
        City city = new City();
        city.setName("Catalog test city");
        city.setSlug("catalog-test-city");
        entityManager.persist(city);

        Gym photographed = catalogGym(city, "Zeta Gym", "fitness-flex-ruse");
        catalogGym(city, "Alpha Gym", "alpha-gym-test");
        GymPhoto gallery = new GymPhoto();
        gallery.setGym(photographed);
        gallery.setImageUrl("/images/gyms/fitness-flex-ruse-02.webp");
        gallery.setAltText("Zeta Gym");
        GymPhoto external = new GymPhoto();
        external.setGym(photographed);
        external.setImageUrl("https://example.com/external-photo.webp");
        external.setAltText("External Zeta Gym photo");
        external.setSortOrder(2);
        GymPhoto cover = new GymPhoto();
        cover.setGym(photographed);
        cover.setImageUrl("/images/gyms/fitness-flex-ruse-01.webp");
        cover.setAltText("Zeta Gym");
        cover.setCoverPhoto(true);
        cover.setSortOrder(1);
        photographed.getPhotos().addAll(List.of(gallery, cover, external));
        entityManager.persist(gallery);
        entityManager.persist(cover);
        entityManager.persist(external);
        entityManager.flush();

        var alphabetical = mvc.perform(get("/gyms").param("city", city.getSlug()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(alphabetical).containsPattern("(?s)Alpha Gym.*Zeta Gym")
                .contains("href=\"/gyms/fitness-flex-ruse\"")
                .contains("src=\"/images/gyms/fitness-flex-ruse-01.webp\"", "class=\"gym-placeholder\"", "<span class=\"gym-placeholder-mark\">AG</span>")
                .doesNotContain("query_place_id=", "fitness-flex-ruse-02.webp");
        var details = mvc.perform(get("/gyms/fitness-flex-ruse"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(details).contains("query_place_id=ChIJsdlNI-9hrkARq0LNbzWxlCg", "target=\"_blank\"")
                .containsPattern("(?s)gym-detail-cover[^>]*fitness-flex-ruse-01.webp.*gym-detail-photos.*fitness-flex-ruse-02.webp")
                .contains("data-external-src=\"https://example.com/external-photo.webp\"")
                .doesNotContain(" src=\"https://example.com/external-photo.webp\"");
        mvc.perform(get("/images/gyms/fitness-flex-ruse-01.webp")).andExpect(status().isOk());
    }

    @Test void gymCommentsValidateEscapeAndEnforceDeletionRights() throws Exception {
        City city = new City();
        city.setName("Comment test city");
        city.setSlug("comment-test-city");
        entityManager.persist(city);
        Gym gym = catalogGym(city, "Comment test gym", "comment-test-gym");
        Review legacy = new Review();
        legacy.setGym(gym);
        legacy.setUser(account);
        legacy.setRating(5);
        legacy.setComment("Old gym review");
        entityManager.persist(legacy);

        User moderator = new User();
        moderator.setUsername("gym-comment-moderator");
        moderator.setEmail("gym-comment-moderator@example.com");
        moderator.setPassword(account.getPassword());
        moderator.setRole(UserRole.MEMBER);
        users.saveAndFlush(moderator);
        String page = "/gyms/" + gym.getSlug();
        String commentUrl = "/gyms/" + gym.getId() + "/review";
        String deleteUrl = "/reviews/" + legacy.getId() + "/delete";

        mvc.perform(get(page)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Old gym review")));
        mvc.perform(post(commentUrl).with(user(account.getUsername())).with(csrf()).param("comment", "  "))
                .andExpect(model().attributeHasFieldErrors("reviewForm", "comment"));
        mvc.perform(post(commentUrl).with(user(account.getUsername())).with(csrf()).param("comment", "<script>alert(1)</script>"))
                .andExpect(redirectedUrl(page + "#reviews"));
        mvc.perform(get(page)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("&lt;script&gt;alert(1)&lt;/script&gt;")));
        assertThat(legacy.getRating()).isEqualTo(5);

        mvc.perform(post(deleteUrl).with(user(moderator.getUsername()).roles("MEMBER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post(deleteUrl).with(user(account.getUsername()).roles("MEMBER")).with(csrf()))
                .andExpect(redirectedUrl(page + "#reviews"));
        assertThat(legacy.getStatus()).isEqualTo(ContentStatus.ARCHIVED);
        assertThat(legacy.getRating()).isEqualTo(5);

        mvc.perform(post(commentUrl).with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("comment", "New gym comment"))
                .andExpect(redirectedUrl(page + "#reviews"));
        moderator.setRole(UserRole.ADMIN);
        users.saveAndFlush(moderator);
        mvc.perform(post(deleteUrl).with(user(moderator.getUsername()).roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl(page + "#reviews"));
        mvc.perform(get(page)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Все още няма коментари.")));
        assertThat(legacy.getRating()).isEqualTo(5);
    }

    private Gym catalogGym(City city, String name, String slug) {
        Gym gym = new Gym();
        gym.setCity(city);
        gym.setName(name);
        gym.setSlug(slug);
        gym.setAddress("Catalog test address");
        gym.setDescription("Catalog test description");
        gym.setStatus(ContentStatus.PUBLISHED);
        entityManager.persist(gym);
        return gym;
    }

    @Test void registrationSignsInAndOpensOptionalProfile() throws Exception {
        String name="new"+UUID.randomUUID().toString().substring(0,10);
        var registration = post("/register").with(csrf()).param("username",name).param("email",name+"@example.com")
                .param("password","password123").param("confirmPassword","password123");
        mvc.perform(registration).andExpect(status().isOk()).andExpect(view().name("auth/register"))
                .andExpect(model().attributeHasFieldErrors("registerRequest", "termsAccepted"));
        assertThat(users.findByUsername(name)).isEmpty();
        mvc.perform(registration.param("termsAccepted","true").param("termsVersion","obsolete"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("registerRequest", "termsAccepted"));
        assertThat(users.findByUsername(name)).isEmpty();
        String version = com.fitpulse.config.LegalTerms.VERSION;
        var result=mvc.perform(post("/register").with(csrf()).param("username",name).param("email",name+"@example.com")
                        .param("password","password123").param("confirmPassword","password123")
                        .param("termsAccepted","true").param("termsVersion",version))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/profile")).andReturn();
        var created = users.findByUsername(name).orElseThrow();
        assertThat(created.getAcceptedTermsVersion()).isEqualTo(version);
        assertThat(created.getTermsAcceptedAt()).isNotNull();
        var session=(MockHttpSession)result.getRequest().getSession();
        assertThat(session.getAttribute("FITPULSE_LOGIN_TOAST")).isNull();
        mvc.perform(get("/profile").session(session)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Добре дошъл във FitPulse!")));
        mvc.perform(get("/programs").session(session)).andExpect(status().isOk());
    }

    @Test void legalPagesAndSettingsArePublicAndEnglishFooterLinksAreRendered() throws Exception {
        var english = new jakarta.servlet.http.Cookie("fitpulse-language", "en");
        for (String path : List.of("/terms", "/privacy", "/cookies", "/login", "/register")) {
            var page = mvc.perform(get(path).cookie(english)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(page).contains("href=\"/terms\"", "href=\"/privacy\"", "href=\"/cookies\"",
                    "Privacy settings", "data-media-banner").doesNotContain("cdn.jsdelivr.net");
        }
        mvc.perform(get("/js/media-preferences.js")).andExpect(status().isOk());
        mvc.perform(get("/css/bootstrap-5.3.3.min.css")).andExpect(status().isOk());
    }
    @Test void ordinaryLoginOpensProfileAndToastIsShownOnce() throws Exception {
        account.setSex("MALE");account.setDisplayName("Иван Петров");users.saveAndFlush(account);
        var result=mvc.perform(post("/login").with(csrf()).param("username",account.getUsername()).param("password","password123").param("returnTo","/gyms")).andExpect(redirectedUrl("/profile")).andReturn();
        var session=(MockHttpSession)result.getRequest().getSession();
        mvc.perform(get("/gyms").session(session)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Добре дошъл отново!")));
        mvc.perform(get("/profile").session(session)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("id=\"login-toast\""))));
    }
    @Test void loginAcceptsEmailIgnoringCaseAndUsesExistingAccount() throws Exception {
        String email = account.getEmail().toUpperCase(Locale.ROOT);
        var result = mvc.perform(post("/login").with(csrf())
                        .param("username", email).param("password", "password123"))
                .andExpect(redirectedUrl("/profile")).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        var context = (org.springframework.security.core.context.SecurityContext)
                session.getAttribute("SPRING_SECURITY_CONTEXT");
        assertThat(context.getAuthentication().getName()).isEqualTo(account.getUsername());

        mvc.perform(post("/login").with(csrf()).param("username", email).param("password", "incorrect"))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(get("/login").param("error", "")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Невалидни данни за вход")));
    }

    @Test void protectedSavedRequestWinsOverLoginOrigin() throws Exception {
        account.setWelcomeShown(false);users.saveAndFlush(account);
        var initial=mvc.perform(get("/progress")).andExpect(status().is3xxRedirection()).andReturn();
        var session=(MockHttpSession)initial.getRequest().getSession();
        mvc.perform(get("/login").session(session).param("returnTo","/gyms")).andExpect(status().isOk());
        mvc.perform(post("/login").session(session).with(csrf()).param("username",account.getUsername()).param("password","password123").param("returnTo","/gyms")).andExpect(redirectedUrl("/progress?continue"));
    }
    @Test void loginWithoutOriginOpensProfile() throws Exception {
        mvc.perform(post("/login").with(csrf()).param("username",account.getUsername()).param("password","password123")).andExpect(redirectedUrl("/profile"));
    }
    @Test void profileAndProgressShareOneWeightWithoutDuplicateOrLostNotes() throws Exception {
        authenticate();completeProfile();
        var today=records.findByUserAndRecordedAt(account,LocalDate.now()).orElseThrow();today.setNote("Запази бележката");records.saveAndFlush(today);
        var profile=userService.getCurrentUserProfileUpdateRequest();profile.setWeight(new BigDecimal("81"));userService.updateCurrentUserProfile(profile);
        assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(1);
        assertThat(records.findById(today.getId()).orElseThrow().getNote()).isEqualTo("Запази бележката");
        ProgressFormRequest form=new ProgressFormRequest();form.setRecordedAt(LocalDate.now());form.setWeight(new BigDecimal("82"));progress.update(today.getId(),form);
        assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("82");
        data.saveWeight(account,new BigDecimal("82"));assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(1);
    }
    @Test void missingPersonalDataIsSavedAndNextPlanOnlyAsksForActivity() throws Exception {
        var t=template();
        var result=mvc.perform(post("/meal-plans/"+t.getId()+"/copy").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("sex","MALE").param("birthDate","1995-05-12").param("height","180").param("weight","80").param("activity","MODERATE")).andExpect(status().isOk()).andExpect(model().attributeExists("preview")).andReturn();
        assertThat(users.findById(account.getId()).orElseThrow().getBirthDate()).isEqualTo(LocalDate.of(1995,5,12));
        assertThat(data.weight(account)).isEqualByComparingTo("80");
        mvc.perform(get("/meal-plans/"+t.getId()+"/personalize").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("name=\"birthDate\"")))).andExpect(content().string(org.hamcrest.Matchers.containsString("Промени")));
    }
    @Test void personalizedCopyKeepsOriginalNameAndInlineWeightUpsertsHistory() throws Exception {
        completeProfile();var t=template();
        mvc.perform(post("/meal-plans/"+t.getId()+"/weight").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("weight","83").accept("application/json")).andExpect(status().isOk()).andExpect(jsonPath("$.weight").value(83));
        var result=mvc.perform(post("/meal-plans/"+t.getId()+"/copy").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("activity","LOW")).andExpect(status().isOk()).andExpect(model().attributeExists("previewToken")).andReturn();
        String token=(String)result.getModelAndView().getModel().get("previewToken");
        mvc.perform(post("/meal-plans/"+t.getId()+"/copy").session((MockHttpSession)result.getRequest().getSession()).with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("activity","LOW").param("action","confirm").param("previewToken",token)).andExpect(status().is3xxRedirection());
        assertThat(personalMeals.findAllByUserOrderByCreatedAtDesc(account)).singleElement().extracting(UserMealPlan::getName).isEqualTo(t.getDisplayName());
        assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(1);
        assertThat(data.weight(account)).isEqualByComparingTo("83");
    }
    @Test void progressAndCatalogRenderSimplifiedViews() throws Exception {
        for(int i=0;i<7;i++){
            ProgressRecord weight=new ProgressRecord();weight.setUser(account);weight.setWeight(new BigDecimal("80"));weight.setRecordedAt(LocalDate.now().minusDays(i));records.save(weight);
            BodyMeasurement measurement=new BodyMeasurement();measurement.setUser(account);measurement.setType("waist");measurement.setRecordedAt(LocalDate.now().minusDays(i));measurement.setValue(new BigDecimal("90"));bodyMeasurements.save(measurement);
        }
        String html=mvc.perform(get("/progress").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(java.util.regex.Pattern.compile("class=\"history-row\"").matcher(html).results().count()).isEqualTo(7);
        assertThat(java.util.regex.Pattern.compile("class=\"history-row history-row-body\"").matcher(html).results().count()).isEqualTo(7);
        assertThat(html).contains("data-show-more","history-table","Тегло (кг)","Стойност (см)");
        mvc.perform(get("/progress").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("measurement-type-select"))).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("lift-chart"))));
        mvc.perform(get("/meal-plans").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("meal-search"))));
    }

    @Autowired ProgramTemplateRepository programTemplates;
    @Autowired UserProgramRepository userPrograms;

    @Test void shortProfileFormPreservesAccountDetailsAndRejectsInvalidData() throws Exception {
        account.setPublicProfile(true);account.setDisplayName("Иван");users.saveAndFlush(account);
        mvc.perform(post("/profile/personal-data").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("sex","MALE").param("birthDate","1995-05-12").param("height","180").param("weight","79").param("username","changed")).andExpect(redirectedUrl("/profile?updated"));
        User saved=users.findById(account.getId()).orElseThrow();
        assertThat(saved.getUsername()).isEqualTo(account.getUsername());assertThat(saved.isPublicProfile()).isTrue();assertThat(saved.getDisplayName()).isEqualTo("Иван");
        mvc.perform(post("/profile/personal-data").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("birthDate",LocalDate.now().plusDays(1).toString()).param("weight","999")).andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("profileUpdateRequest","birthDate","weight"));
        assertThat(data.weight(account)).isEqualByComparingTo("79");
    }
    @Test void existingAddProgramActionKeepsItsCopyAndReadOnlyExerciseCards() throws Exception {
        ProgramTemplate t=new ProgramTemplate();t.setName("Готова програма");t.setDescription("Техника");t.setTrainingDays(3);t.setGoal(FitnessGoal.MUSCLE);t.setLocation(TrainingLocation.GYM);t.setExperience(ExperienceLevel.BEGINNER);programTemplates.saveAndFlush(t);
        mvc.perform(get("/programs/"+t.getId()).with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("action=\"/programs/"+t.getId()+"/copy\"")));
        mvc.perform(post("/programs/"+t.getId()+"/copy").with(user(account.getUsername()).roles("MEMBER")).with(csrf())).andExpect(status().is3xxRedirection());
        UserProgram personal=userPrograms.findAllByUserOrderByCreatedAtDesc(account).getFirst();
        assertThat(personal.getName()).isEqualTo(t.getDisplayName());assertThat(personal.getItems()).isNotEmpty();
        mvc.perform(get("/programs/my/"+personal.getId()).with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("exercise-prescription"))).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Редактирай упражнението")))).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/calendar"))));
    }
    @Test void newFlywayMigrationPreservesExistingUserRows(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        String url="jdbc:h2:mem:ui-migration-"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1";
        try(var connection=java.sql.DriverManager.getConnection(url,"sa","");var statement=connection.createStatement()) {
            statement.execute("CREATE TABLE users (id INT PRIMARY KEY, username VARCHAR(30))");statement.execute("INSERT INTO users VALUES (1,'existing')");
        }
        try(var source=new org.springframework.core.io.ClassPathResource("db/migration/V29__profile_personal_data.sql").getInputStream()) {
            java.nio.file.Files.copy(source,directory.resolve("V29__profile_personal_data.sql"));
        }
        try(var source=new org.springframework.core.io.ClassPathResource("db/migration/V30__first_login_welcome.sql").getInputStream()) {
            java.nio.file.Files.copy(source,directory.resolve("V30__first_login_welcome.sql"));
        }
        var flyway=org.flywaydb.core.Flyway.configure().dataSource(url,"sa","").locations("filesystem:"+directory.toAbsolutePath()).baselineOnMigrate(true).baselineVersion("28").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
        try(var connection=java.sql.DriverManager.getConnection(url,"sa","");var statement=connection.createStatement();var result=statement.executeQuery("SELECT username,sex,birth_date,height,welcome_shown FROM users WHERE id=1")) {
            assertThat(result.next()).isTrue();assertThat(result.getString("username")).isEqualTo("existing");assertThat(result.getString("sex")).isNull();assertThat(result.getDate("birth_date")).isNull();assertThat(result.getBoolean("welcome_shown")).isTrue();
        }
    }

    @Test void firstLoginIsPersistedAndOnlyRedirectsNewAccountsOnce() throws Exception {
        account.setWelcomeShown(false);users.saveAndFlush(account);
        var first=mvc.perform(post("/login").with(csrf()).param("username",account.getUsername()).param("password","password123").param("returnTo","/")).andExpect(redirectedUrl("/profile")).andReturn();
        assertThat(users.findById(account.getId()).orElseThrow().isWelcomeShown()).isTrue();
        var session=(MockHttpSession)first.getRequest().getSession();
        mvc.perform(get("/profile").session(session)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Попълни данните си, за да създаваме хранителни режими специално за теб.")));
        mvc.perform(get("/profile").session(session)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Добре дошъл във FitPulse!"))));
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/login").with(csrf()).param("username",account.getUsername()).param("password","password123").param("returnTo","/gyms")).andExpect(redirectedUrl("/profile"));
    }
    @Test void completedProfileHidesPersonalCardAndEditFormKeepsValues() throws Exception {
        completeProfile();
        mvc.perform(get("/profile").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("personal-data-panel"))));
        mvc.perform(get("/profile/edit").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(model().attributeExists("profileUpdateRequest")).andExpect(content().string(org.hamcrest.Matchers.containsString("180")));
        mvc.perform(get("/programs").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("data-filter=\"location\""))).andExpect(content().string(org.hamcrest.Matchers.containsString("program-filters.js"))).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Име или описание"))));
    }

    @Autowired ProgressDashboardService dashboard;
    @Test void periodControlsStatisticsAndBodyHistoryHasStableDateTieOrder() throws Exception {
        ProgressRecord old=new ProgressRecord();old.setUser(account);old.setRecordedAt(LocalDate.now().minusDays(60));old.setWeight(new BigDecimal("90"));records.saveAndFlush(old);
        ProgressRecord latest=new ProgressRecord();latest.setUser(account);latest.setRecordedAt(LocalDate.now());latest.setWeight(new BigDecimal("80"));records.saveAndFlush(latest);
        BodyMeasurement first=new BodyMeasurement();first.setUser(account);first.setType("waist");first.setRecordedAt(LocalDate.now());first.setValue(new BigDecimal("90"));bodyMeasurements.saveAndFlush(first);
        BodyMeasurement second=new BodyMeasurement();second.setUser(account);second.setType("chest");second.setRecordedAt(LocalDate.now());second.setValue(new BigDecimal("100"));bodyMeasurements.saveAndFlush(second);
        mvc.perform(get("/progress/data").param("period","30").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(jsonPath("$.current").value(80)).andExpect(jsonPath("$.change").value(0)).andExpect(jsonPath("$.weights.length()").value(1));
        mvc.perform(get("/progress/data").param("period","90").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andExpect(jsonPath("$.change").value(-10)).andExpect(jsonPath("$.weights.length()").value(2));
        authenticate();assertThat(dashboard.history()).extracting(ProgressDashboardService.Measurement::id).containsExactly(first.getId(),second.getId());
        assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(2);
    }

    @Test void returningGreetingUsesProfileSexOrNeutralText() throws Exception {
        account.setSex("FEMALE");users.saveAndFlush(account);
        mvc.perform(post("/login").with(csrf()).param("username",account.getUsername()).param("password","password123")).andExpect(redirectedUrl("/profile")).andExpect(request().sessionAttribute("FITPULSE_LOGIN_TOAST","Добре дошла отново!"));
        account.setSex(null);users.saveAndFlush(account);
        mvc.perform(post("/login").with(csrf()).param("username",account.getUsername()).param("password","password123")).andExpect(redirectedUrl("/profile")).andExpect(request().sessionAttribute("FITPULSE_LOGIN_TOAST","Здравей отново!"));
    }

    @Test void profileWeightAddsTodayAndKeepsEarlierMeasurementsAndDailyMetadata() throws Exception {
        authenticate();
        ProgressFormRequest old=new ProgressFormRequest();old.setRecordedAt(LocalDate.now().minusDays(1));old.setWeight(new BigDecimal("77"));old.setNote("Earlier measurement");progress.create(old);
        assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("77");
        var previous=records.findByUserAndRecordedAt(account,old.getRecordedAt()).orElseThrow();
        mvc.perform(post("/profile/edit").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("username",account.getUsername()).param("email",account.getEmail()).param("weight","78")).andExpect(redirectedUrl("/profile?updated"));
        assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(2);
        assertThat(previous.getWeight()).isEqualByComparingTo("77");assertThat(previous.getNote()).isEqualTo("Earlier measurement");
        var today=records.findByUserAndRecordedAt(account,LocalDate.now()).orElseThrow();var todayId=today.getId();today.setNote("Keep today's note");today.setBodyFatPercentage(new BigDecimal("15"));records.saveAndFlush(today);
        authenticate();var form=userService.getCurrentUserProfileUpdateRequest();form.setWeight(new BigDecimal("79"));userService.updateCurrentUserProfile(form);userService.updateCurrentUserProfile(form);
        assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(2);
        var updated=records.findByUserAndRecordedAt(account,LocalDate.now()).orElseThrow();assertThat(updated.getId()).isEqualTo(todayId);assertThat(updated.getWeight()).isEqualByComparingTo("79");assertThat(updated.getNote()).isEqualTo("Keep today's note");assertThat(updated.getBodyFatPercentage()).isEqualByComparingTo("15");
    }
    @Test void historicalEditsAndDeletesRecomputeCurrentWeightByMeasurementDate() {
        authenticate();
        for(int days=3;days>=1;days--){ProgressFormRequest form=new ProgressFormRequest();form.setRecordedAt(LocalDate.now().minusDays(days));form.setWeight(BigDecimal.valueOf(79-days));progress.create(form);}
        var oldest=records.findByUserAndRecordedAt(account,LocalDate.now().minusDays(3)).orElseThrow();
        var middle=records.findByUserAndRecordedAt(account,LocalDate.now().minusDays(2)).orElseThrow();
        var latest=records.findByUserAndRecordedAt(account,LocalDate.now().minusDays(1)).orElseThrow();
        assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("78");
        ProgressFormRequest edit=new ProgressFormRequest();edit.setRecordedAt(LocalDate.now());edit.setWeight(new BigDecimal("80"));progress.update(oldest.getId(),edit);
        assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("80");
        edit.setRecordedAt(LocalDate.now().minusDays(4));progress.update(oldest.getId(),edit);
        assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("78");
        progress.delete(latest.getId());assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("77");
        progress.delete(middle.getId());assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isEqualByComparingTo("80");
        progress.delete(oldest.getId());assertThat(userService.getCurrentUserProfileUpdateRequest().getWeight()).isNull();
    }
    @Test void mealCalculationUsesSharedHistoryInsteadOfStalePostedWeight() throws Exception {
        completeProfile();var t=template();authenticate();
        var today=records.findByUserAndRecordedAt(account,LocalDate.now()).orElseThrow();
        ProgressFormRequest change=new ProgressFormRequest();change.setRecordedAt(LocalDate.now());change.setWeight(new BigDecimal("84"));progress.update(today.getId(),change);
        var result=mvc.perform(post("/meal-plans/"+t.getId()+"/copy").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("weight","80").param("activity","LOW")).andExpect(status().isOk()).andExpect(model().attributeExists("preview")).andReturn();
        var resolved=(MealPersonalizationForm)result.getModelAndView().getModel().get("personalization");assertThat(resolved.getWeight()).isEqualByComparingTo("84");assertThat(data.weight(account)).isEqualByComparingTo("84");assertThat(records.findAllByUserOrderByRecordedAtDesc(account)).hasSize(1);
        String token=(String)result.getModelAndView().getModel().get("previewToken");
        authenticate();change.setWeight(new BigDecimal("85"));progress.update(today.getId(),change);
        mvc.perform(post("/meal-plans/"+t.getId()+"/copy").session((MockHttpSession)result.getRequest().getSession()).with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("weight","84").param("activity","LOW").param("action","confirm").param("previewToken",token)).andExpect(status().isOk()).andExpect(model().attributeExists("error"));
        assertThat(personalMeals.findAllByUserOrderByCreatedAtDesc(account)).isEmpty();assertThat(data.weight(account)).isEqualByComparingTo("85");
        var fresh=mvc.perform(post("/meal-plans/"+t.getId()+"/copy").with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("activity","LOW")).andExpect(model().attributeExists("preview")).andReturn();
        String freshToken=(String)fresh.getModelAndView().getModel().get("previewToken");
        authenticate();progress.delete(today.getId());
        mvc.perform(post("/meal-plans/"+t.getId()+"/copy").session((MockHttpSession)fresh.getRequest().getSession()).with(user(account.getUsername()).roles("MEMBER")).with(csrf()).param("weight","85").param("activity","LOW").param("action","confirm").param("previewToken",freshToken)).andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("personalization","weight"));
        assertThat(data.weight(account)).isNull();assertThat(personalMeals.findAllByUserOrderByCreatedAtDesc(account)).isEmpty();

    }

    @Autowired GymSuggestionRepository navSuggestions;
    @Autowired SupportMessageRepository navMessages;
    @Autowired GymDirectoryService navGyms;
    @Test void navigationShortcutsRespectGuestMemberAndAdminRoles() throws Exception {
        String guest=mvc.perform(get("/")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(guest).doesNotContain("data-profile-shortcut","data-admin-shortcut");
        String member=mvc.perform(get("/").with(user(account.getUsername()).roles("MEMBER"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(member).contains("data-profile-shortcut","fitpulse-menu-toggle").doesNotContain("data-admin-shortcut","nav-notification-dot");
        String admin=mvc.perform(get("/").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(admin).contains("data-admin-shortcut","data-profile-shortcut","fitpulse-menu-toggle").doesNotContain("nav-notification-dot");
        assertThat(admin.indexOf("data-admin-shortcut")).isLessThan(admin.indexOf("data-profile-shortcut"));
        assertThat(admin.indexOf("data-profile-shortcut")).isLessThan(admin.indexOf("fitpulse-menu-toggle"));
    }
    @Test void adminDotLightsForANewSuggestionUntilTheAdminOpensSuggestions() throws Exception {
        // The admin's first look sets the starting point; only what arrives after it is new.
        mvc.perform(get("/").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("nav-notification-dot"))));
        GymSuggestion suggestion=new GymSuggestion();suggestion.setName("Test suggestion");suggestion.setCityName("Test city");suggestion.setAddress("Test address");suggestion.setDetails("Test details");suggestion.setStatus(ContentStatus.PENDING);navSuggestions.saveAndFlush(suggestion);
        mvc.perform(get("/").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("nav-notification-dot")));
        // The dashboard is not a section: the dot stays and the card says what is new.
        mvc.perform(get("/admin").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("nav-notification-dot"))).andExpect(content().string(org.hamcrest.Matchers.containsString("admin-new-badge")));
        mvc.perform(get("/admin/suggestions").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("nav-notification-dot"))));
        mvc.perform(get("/").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("nav-notification-dot"))));
        assertThat(navSuggestions.findById(suggestion.getId()).orElseThrow().getStatus()).isEqualTo(ContentStatus.PENDING);
    }
    @Test void openingTheMessagesSectionClearsTheDotForNewSupportMessages() throws Exception {
        mvc.perform(get("/").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk());
        var message=navMessages.saveAndFlush(new SupportMessage(SupportCategory.QUESTION,"Test question","Test description","test@example.com",null));
        mvc.perform(get("/admin").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("nav-notification-dot")));
        mvc.perform(get("/admin/messages").with(user(account.getUsername()).roles("ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("nav-notification-dot"))));
        assertThat(navMessages.findById(message.getId()).orElseThrow().getStatus()).isEqualTo(SupportStatus.NEW);
    }
    @Test void navIndicatorIsNeverComputedForRegularUsers() {
        var advice=new com.fitpulse.controller.NavigationModelAdvice(null);
        var service=org.mockito.Mockito.mock(com.fitpulse.service.AdminNotifications.class);
        org.springframework.beans.factory.ObjectProvider<com.fitpulse.service.AdminNotifications> provider=new org.springframework.beans.factory.ObjectProvider<>(){
            @Override public com.fitpulse.service.AdminNotifications getObject(){return service;}
            @Override public com.fitpulse.service.AdminNotifications getObject(Object... args){return service;}
            @Override public com.fitpulse.service.AdminNotifications getIfAvailable(){return service;}
            @Override public com.fitpulse.service.AdminNotifications getIfUnique(){return service;}};
        org.springframework.test.util.ReflectionTestUtils.setField(advice,"notifications",provider);
        var member=UsernamePasswordAuthenticationToken.authenticated("member",null,List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_MEMBER")));
        var admin=UsernamePasswordAuthenticationToken.authenticated("admin",null,List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")));
        var model=new org.springframework.ui.ExtendedModelMap();
        advice.adminNotifications(model,member);
        assertThat(((java.util.function.BooleanSupplier)model.get("adminTaskIndicator")).getAsBoolean()).isFalse();org.mockito.Mockito.verifyNoInteractions(service);
        var counts=new java.util.EnumMap<com.fitpulse.model.entity.AdminSectionSeen.Section,Long>(com.fitpulse.model.entity.AdminSectionSeen.Section.class);
        counts.put(com.fitpulse.model.entity.AdminSectionSeen.Section.REVIEWS,1L);
        org.mockito.Mockito.when(service.newCounts("admin")).thenReturn(counts);
        model=new org.springframework.ui.ExtendedModelMap();advice.adminNotifications(model,admin);
        assertThat(((java.util.function.BooleanSupplier)model.get("adminTaskIndicator")).getAsBoolean()).isTrue();
    }

    @Test void guestHomeIsALandingPageWithSignInLanguageAndThemeInTheTopBar() throws Exception {
        String bg = mvc.perform(get("/")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String bar = bg.substring(bg.indexOf("<nav "), bg.indexOf("</nav>"));
        assertThat(bar).contains("class=\"container fp-landing-bar\"", "href=\"/login?returnTo=", ">Вход<", "data-theme-toggle", "data-language-toggle")
                .doesNotContain("/register", "href=\"/about\"", "data-install-fitpulse", "id=\"fitpulse-menu-toggle\"", "id=\"fitpulse-menu\"", "nav-slogan");
        // Phones: the whole photo first, then the title and the button below it; install steps are marked per system.
        assertThat(bg.indexOf("fp-landing-hero-image")).isLessThan(bg.indexOf("id=\"landing-title\""));
        assertThat(bg).contains("data-platform=\"ios\"", "data-platform=\"android\"").doesNotContain("fp-landing-language");
        assertThat(bg).contains("Програми за дома и фитнеса, хранителен режим със заменки и проследяване на прогреса — безплатно.",
                        "Безплатна бета версия", "Какво получаваш", "Как работи", "Фитнеси в Русе", "href=\"/gyms?city=ruse\"",
                        "Безплатно ли е?", "Трябва ли ми фитнес?", "За начинаещи ли е?", "Инсталирай на телефона", "iPhone", "Android",
                        "/images/landing/screen-today.webp", "/images/landing/screen-training.webp", "/images/landing/screen-nutrition.webp")
                .contains("/images/gyms/adeo-performance-ruse-03.webp", "alt=\"Adeo Performance\"").doesNotContain("screen-today-en.webp", "atlet-fitness-ruse-01")
                .containsOnlyOnce("data-install-fitpulse").containsOnlyOnce("data-language-toggle")
                .contains("href=\"/register?returnTo=/profile\" data-fixed-return>Започни безплатно</a>");
        for (String image : List.of("screen-today", "screen-today-en", "screen-training", "screen-nutrition"))
            mvc.perform(get("/images/landing/" + image + ".webp")).andExpect(status().isOk());
        String en = mvc.perform(get("/").cookie(new jakarta.servlet.http.Cookie("fitpulse-language", "en"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(en).contains("Workouts and nutrition tailored to you", "Start for free", "Free beta version", "What you get", "How it works",
                "Gyms in Ruse", "Is it free?", "Do I need a gym?", "Is it for beginners?", "Install on your phone", ">Sign in<")
                .doesNotContain("Започни безплатно", "Фитнеси в Русе", "??landing");
        assertThat(en).contains("/images/landing/screen-today-en.webp", "/images/gyms/adeo-performance-ruse-03.webp").doesNotContain("screen-today.webp");
    }
}
