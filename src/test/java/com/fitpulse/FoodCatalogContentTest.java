package com.fitpulse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The generated USDA food catalog (V41) and the Bulgarian dishes in content/extra-foods.json. */
class FoodCatalogContentTest {

    @Test void migrationCreatesTheWholeCatalogWithBulgarianNamesAndPortions() throws Exception {
        String sql = new String(new ClassPathResource("db/migration/V41__food_catalog.sql").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(sql).doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("UPDATE ").doesNotContain("\\");
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:food-catalog;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
             var statement = connection.createStatement()) {
            for (String part : sql.split(";\\s*\\n")) {
                String command = part.lines().filter(line -> !line.startsWith("--")).reduce("", (a, b) -> a + "\n" + b).strip();
                if (!command.isEmpty()) statement.execute(command);
            }
            assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog")).isEqualTo(7793);
            assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog WHERE name_bg IS NOT NULL")).isGreaterThanOrEqualTo(300);
            assertThat(count(statement, "SELECT COUNT(DISTINCT LOWER(name_bg)) FROM food_catalog WHERE name_bg IS NOT NULL"))
                    .isEqualTo(count(statement, "SELECT COUNT(*) FROM food_catalog WHERE name_bg IS NOT NULL"));
            assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog WHERE source <> 'USDA SR Legacy' OR source_date <> DATE '2018-04-01'")).isZero();
            assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog WHERE kcal < 0 OR kcal > 902 OR protein < 0 OR carbs < 0 OR fat < 0 OR protein + carbs + fat > 100.5")).isZero();
            assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog_portions WHERE grams <= 0")).isZero();
            assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog_portions WHERE label_bg IS NOT NULL")).isGreaterThan(5000);
            // Searching in Bulgarian finds the everyday foods, also by a synonym.
            for (String word : new String[]{"яйце", "хляб", "банан", "ориз", "пилешко филе", "кисело мляко", "бяло сирене", "бира", "кафе", "олио"}) {
                assertThat(count(statement, "SELECT COUNT(*) FROM food_catalog WHERE LOWER(name_bg) LIKE '%" + word + "%' OR LOWER(synonyms) LIKE '%" + word + "%'"))
                        .as(word).isPositive();
            }
            var egg = statement.executeQuery("SELECT f.kcal, p.label_bg, p.grams FROM food_catalog f JOIN food_catalog_portions p ON p.food_id = f.id "
                    + "WHERE f.name_bg = 'Яйце' ORDER BY p.sort_order");
            assertThat(egg.next()).isTrue();
            assertThat(egg.getBigDecimal(1)).isEqualByComparingTo("143");
            assertThat(egg.getString(2)).isEqualTo("1 бр. голям");
            assertThat(egg.getBigDecimal(3)).isEqualByComparingTo("50");
        }
    }

    @Test void extraFoodsHaveBulgarianNamesUsualPortionsAndARecordedSource() throws Exception {
        JsonNode foods = new ObjectMapper().readTree(new ClassPathResource("content/extra-foods.json").getInputStream()).get("foods");
        assertThat(foods.size()).isGreaterThanOrEqualTo(60);
        Set<String> codes = new HashSet<>(), names = new HashSet<>();
        for (JsonNode food : foods) {
            String name = food.get("name").asText();
            assertThat(codes.add(food.get("code").asText())).as(name).isTrue();
            assertThat(names.add(name.toLowerCase(Locale.ROOT))).as(name).isTrue();
            assertThat(name).matches("[А-Яа-я0-9 ()-]+");
            assertThat(food.get("source").asText()).as(name).satisfiesAnyOf(
                    s -> assertThat(s).startsWith("USDA SR Legacy (2018-04), най-близък аналог: NDB "),
                    s -> assertThat(s).startsWith("Изчислено от съставките с USDA SR Legacy (2018-04)"));
            assertThat(food.get("sourceDate").asText()).isEqualTo("2018-04-01");
            JsonNode v = food.get("per100g");
            double kcal = v.get("kcal").asDouble(), atwater = 4 * v.get("protein").asDouble() + 4 * v.get("carbs").asDouble() + 9 * v.get("fat").asDouble();
            assertThat(kcal).as(name).isBetween(10.0, 650.0);
            // Energy matches the macros, except for drinks whose energy comes from alcohol.
            if (!food.get("source").asText().contains("beverage")) assertThat(Math.abs(kcal - atwater)).as(name).isLessThan(Math.max(12, kcal * 0.08));
            assertThat(food.get("portions").size()).as(name).isPositive();
            int pieces = 0;
            for (JsonNode portion : food.get("portions")) {
                assertThat(portion.get("grams").asDouble()).as(name).isPositive();
                assertThat(portion.get("label").asText()).as(name).isNotBlank();
                if (portion.path("piece").asBoolean()) pieces++;
            }
            assertThat(pieces).as(name).isLessThanOrEqualTo(1);
        }
        assertThat(names).contains("мусака", "баница със сирене", "кебапче", "кюфте", "шопска салата", "пица", "бира", "шоколад", "вафла", "боза", "лютеница");
    }

    private static long count(java.sql.Statement statement, String sql) throws Exception {
        try (var result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }
}
