package com.fitpulse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitpulse.model.entity.OffPlanEntry;
import com.fitpulse.model.entity.User;
import com.fitpulse.model.enums.UserRole;
import com.fitpulse.repository.OffPlanEntryRepository;
import com.fitpulse.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "+ Добави извън режима": search, saving, the day's totals and that nobody sees or changes another user's entries. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@Transactional
class OffPlanIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired OffPlanEntryRepository entries;
    @Autowired ObjectMapper mapper;
    @Autowired jakarta.persistence.EntityManager entityManager;

    User alice;
    User bob;
    final LocalDate today = LocalDate.now(ZoneId.of("Europe/Sofia"));

    @BeforeEach void setup() {
        alice = account("alice");
        bob = account("bob");
    }

    User account(String prefix) {
        var account = new User();
        account.setUsername(prefix + UUID.randomUUID().toString().substring(0, 10));
        account.setEmail(account.getUsername() + "@example.com");
        account.setPassword("not-used");
        account.setRole(UserRole.MEMBER);
        return users.saveAndFlush(account);
    }

    RequestPostProcessor as(User account) {
        return user(account.getUsername()).roles("MEMBER");
    }

    long add(User account, String name, String grams, String kcal) throws Exception {
        mvc.perform(post("/meal-plans/off-plan").with(as(account)).with(csrf())
                        .param("date", today.toString()).param("name", name).param("grams", grams)
                        .param("kcal", kcal).param("protein", "6.8").param("carbs", "11.5").param("fat", "8.9")
                        .param("sourceRef", "extra:musaka"))
                .andExpect(status().isNoContent());
        return entries.findAllByUserAndDateOrderByTimeAscIdAsc(account, today).getLast().getId();
    }

    String card(User account) throws Exception {
        return mvc.perform(get("/meal-plans/intake").with(as(account))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    JsonNode json(String url, User account) throws Exception {
        return mapper.readTree(mvc.perform(get(url).with(as(account))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test void recentShowsUpToSixDifferentFoodsFromTheLastThirtyDays() throws Exception {
        // 31 days ago: too old for "Скорошни".
        entries.saveAndFlush(new OffPlanEntry(alice, today.minusDays(30), java.time.LocalTime.NOON, "Стара баница", 200, 300,
                10, 30, 15, "manual", "manual", java.time.LocalDateTime.now().minusDays(30)));
        add(alice, "Мусака", "350", "153");
        for (String food : java.util.List.of("Вафла", "Банан", "Кисело мляко", "Ябълка", "Шоколад", "Боза")) add(alice, food, "100", "100");
        add(alice, "мусака ", "200", "153"); // the same food again, other amount and case: shown once, latest amount

        JsonNode recent = json("/meal-plans/off-plan/recent", alice);
        var names = new java.util.ArrayList<String>();
        recent.forEach(food -> names.add(food.get("name").asText().strip()));
        assertThat(names).hasSize(6).doesNotHaveDuplicates().doesNotContain("Стара баница", "Вафла");
        assertThat(names.getFirst()).isEqualToIgnoringCase("мусака");
        assertThat(recent.get(0).get("grams").asDouble()).isEqualTo(200.0);
    }

    @Test void aUserNeitherSeesNorDeletesNorRepeatsAnotherUsersEntries() throws Exception {
        long aliceEntry = add(alice, "Мусака на Алиса", "350", "153");

        // Alice sees her own entry; it counts towards the day with a neutral line.
        assertThat(card(alice)).contains("Мусака на Алиса", "Днес извън режима", "+536 ккал извън плана днес",
                "/meal-plans/off-plan/" + aliceEntry + "/delete");
        // Bob sees nothing of it: not in the card and not in "Скорошни".
        assertThat(card(bob)).doesNotContain("Мусака на Алиса", "/meal-plans/off-plan/" + aliceEntry + "/", "Днес извън режима");
        assertThat(json("/meal-plans/off-plan/recent", bob)).isEmpty();
        assertThat(json("/meal-plans/off-plan/recent", alice).get(0).get("name").asText()).isEqualTo("Мусака на Алиса");

        // Bob can neither delete nor copy it.
        mvc.perform(post("/meal-plans/off-plan/" + aliceEntry + "/delete").with(as(bob)).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/meal-plans/off-plan/" + aliceEntry + "/repeat").with(as(bob)).with(csrf())
                .param("date", today.toString())).andExpect(status().isNotFound());
        entityManager.flush();
        assertThat(entries.findById(aliceEntry)).isPresent();
        assertThat(entries.findAllByUserAndDateOrderByTimeAscIdAsc(bob, today)).isEmpty();

        // Without a CSRF token nothing is deleted either.
        mvc.perform(post("/meal-plans/off-plan/" + aliceEntry + "/delete").with(as(bob)).header("Sec-Fetch-Mode", "cors")).andExpect(status().isForbidden());
        // A plain form post (no fetch) goes back to the start page instead of an error page; still nothing is deleted.
        mvc.perform(post("/meal-plans/off-plan/" + aliceEntry + "/delete").with(as(bob))).andExpect(status().is3xxRedirection());
        assertThat(entries.findById(aliceEntry)).isPresent();

        // Alice can repeat and delete her own entry.
        mvc.perform(post("/meal-plans/off-plan/" + aliceEntry + "/repeat").with(as(alice)).with(csrf())
                .param("date", today.toString())).andExpect(status().isNoContent());
        assertThat(entries.findAllByUserAndDateOrderByTimeAscIdAsc(alice, today)).hasSize(2);
        mvc.perform(post("/meal-plans/off-plan/" + aliceEntry + "/delete").with(as(alice)).with(csrf())).andExpect(status().isNoContent());
        entityManager.flush();
        assertThat(entries.findById(aliceEntry)).isEmpty();
    }

    @Test void savingCalculatesTotalsFromValuesPer100GramsAndRejectsInvalidInput() throws Exception {
        add(alice, "Мусака", "350", "153");
        OffPlanEntry saved = entries.findAllByUserAndDateOrderByTimeAscIdAsc(alice, today).getFirst();
        assertThat(saved.getCalories()).isEqualTo(535.5);
        assertThat(saved.getProtein()).isEqualTo(23.8);
        assertThat(saved.getSource()).isEqualTo("FitPulse ястия (по USDA SR Legacy)");

        for (String[] bad : new String[][]{{"grams", "0"}, {"grams", "6000"}, {"kcal", "-1"}, {"protein", "120"}, {"sourceRef", "http://x"},
                {"date", today.plusDays(1).toString()}, {"name", " "}}) {
            var values = new java.util.LinkedHashMap<>(java.util.Map.of("date", today.toString(), "name", "Вафла", "grams", "35", "kcal", "502",
                    "protein", "5", "carbs", "60", "fat", "25", "sourceRef", "manual"));
            values.put(bad[0], bad[1]);
            var request = post("/meal-plans/off-plan").with(as(alice)).with(csrf());
            values.forEach(request::param);
            mvc.perform(request).andExpect(status().isBadRequest());
        }
        assertThat(entries.findAllByUserAndDateOrderByTimeAscIdAsc(alice, today)).hasSize(1);
    }

    @Test void searchReadsTheAmountAndFindsBulgarianDishesFirstThenTheUsdaCatalog() throws Exception {
        JsonNode musaka = search("мусака 350 г");
        assertThat(musaka.get("quantity").get("amount").asDouble()).isEqualTo(350);
        assertThat(musaka.get("quantity").get("unit").asText()).isEqualTo("GRAM");
        assertThat(musaka.get("results").get(0).get("key").asText()).isEqualTo("extra:musaka");
        assertThat(musaka.get("results").get(0).get("grams").asDouble()).isEqualTo(350);

        // "2 вафли": plural form and pieces times the usual piece (35 g).
        JsonNode wafers = search("2 вафли");
        assertThat(wafers.get("results").get(0).get("key").asText()).isEqualTo("extra:vafla");
        assertThat(wafers.get("results").get(0).get("grams").asDouble()).isEqualTo(70);

        // Without an amount: the usual portions are offered and no grams are guessed.
        JsonNode beer = search("бира");
        assertThat(beer.get("quantity").isNull()).isTrue();
        assertThat(beer.get("results").get(0).get("portions").size()).isPositive();
        assertThat(beer.get("results").get(0).get("grams").isNull()).isTrue();

        // The USDA catalog by Bulgarian synonym, after the dishes.
        entityManager.createNativeQuery("INSERT INTO food_catalog (id, source, source_id, source_date, name_en, name_bg, synonyms, category, kcal, protein, carbs, fat) "
                + "VALUES (990001, 'USDA SR Legacy', '99001', DATE '2018-04-01', 'Test egg, whole, raw', 'Тестово яйце', 'кокоше тестово яйце, тестови яйца', 'Test', 143.00, 12.56, 0.72, 9.51)").executeUpdate();
        entityManager.createNativeQuery("INSERT INTO food_catalog_portions (id, food_id, label_en, label_bg, grams, sort_order) "
                + "VALUES (990001, 990001, '1 large', '1 бр. голямо', 50.00, 1)").executeUpdate();
        entityManager.flush();
        entityManager.clear();
        JsonNode eggs = search("3 тестови яйца");
        JsonNode egg = eggs.get("results").get(0);
        assertThat(egg.get("key").asText()).isEqualTo("usda:99001");
        assertThat(egg.get("name").asText()).isEqualTo("Тестово яйце");
        assertThat(egg.get("source").asText()).isEqualTo("USDA FoodData Central, SR Legacy");
        assertThat(egg.get("grams").asDouble()).isEqualTo(150);

        // A barcode that is not a barcode is rejected before any network call.
        mvc.perform(get("/meal-plans/off-plan/barcode/12ab").with(as(alice))).andExpect(status().isBadRequest());
        // Guests are sent to the login page.
        mvc.perform(get("/meal-plans/off-plan/search").param("q", "бира")).andExpect(status().is3xxRedirection());
    }

    @Test void theBarcodeScannerIsServedFromThisServerWithItsLicenses() throws Exception {
        mvc.perform(get("/js/vendor/barcode-detector-3.2.5.js")).andExpect(status().isOk());
        mvc.perform(get("/js/vendor/zxing_reader-3.1.8.wasm")).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().contentType("application/wasm"));
        mvc.perform(get("/js/vendor/THIRD-PARTY-LICENSES.txt")).andExpect(status().isOk());
        String dialog = card(alice).isEmpty() ? "" : mvc.perform(get("/").with(as(alice))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(dialog).contains("data-scanner-url=\"/js/vendor/barcode-detector-3.2.5.js\"", "data-scanner-wasm=\"/js/vendor/zxing_reader-3.1.8.wasm\"")
                .doesNotContain("jsdelivr", "unpkg");
        assertThat(mvc.perform(get("/terms")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("/js/vendor/THIRD-PARTY-LICENSES.txt", "zxing-cpp (Apache 2.0)", "Open Food Facts</a> (ODbL 1.0)");
    }

    JsonNode search(String query) throws Exception {
        return mapper.readTree(mvc.perform(get("/meal-plans/off-plan/search").param("q", query).with(as(alice))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
