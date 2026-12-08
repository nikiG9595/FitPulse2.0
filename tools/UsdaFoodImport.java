import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

/**
 * Builds the FitPulse food catalog from USDA FoodData Central "SR Legacy" (April 2018, public domain / CC0).
 *
 * 1. Download once (not committed, see .gitignore):
 *      curl -L -o tools/usda/raw/sr_legacy_csv_2018-04.zip https://fdc.nal.usda.gov/fdc-datasets/FoodData_Central_sr_legacy_food_csv_2018-04.zip
 *      unzip it into tools/usda/raw/
 * 2. Run from the project root (Jackson from the local Maven repository):
 *      java -cp "$HOME/.m2/repository/com/fasterxml/jackson/core/jackson-databind/2.19.2/jackson-databind-2.19.2.jar;
 *                $HOME/.m2/repository/com/fasterxml/jackson/core/jackson-core/2.19.2/jackson-core-2.19.2.jar;
 *                $HOME/.m2/repository/com/fasterxml/jackson/core/jackson-annotations/2.19.2/jackson-annotations-2.19.2.jar"
 *           tools/UsdaFoodImport.java
 *
 * Writes:
 *   src/main/resources/db/migration/V41__food_catalog.sql  - tables food_catalog and food_catalog_portions with every SR Legacy food:
 *       English name, Bulgarian name and synonyms (tools/usda/bg-names.txt), kcal/protein/carbs/fat per 100 g,
 *       standard portions (weight-only portions such as "oz" and "lb" are left out), source and release date.
 *   src/main/resources/content/extra-foods.json            - Bulgarian dishes and treats (tools/usda/extra-foods-recipes.json),
 *       per 100 g from the closest USDA analog or computed from the ingredients, with the source written down.
 */
public class UsdaFoodImport {
    static final String SOURCE = "USDA SR Legacy";
    static final String RELEASE = "2018-04-01";
    static final Path RAW = Path.of("tools/usda/raw/FoodData_Central_sr_legacy_food_csv_2018-04");
    static final Set<String> WEIGHT_ONLY = Set.of("oz", "lb", "oz, boneless", "oz, with bone", "g", "gram", "grams", "kg");

    record Food(String fdcId, String ndb, String description, String category, BigDecimal[] values) {}
    record Portion(String labelEn, String labelBg, BigDecimal grams) {}
    record Bg(String name, String synonyms) {}

    public static void main(String[] args) throws IOException {
        Map<String, BigDecimal[]> nutrients = nutrients();
        Map<String, String> categories = new HashMap<>();
        for (var row : csv("food_category.csv")) categories.put(row.get(0), row.get(2));
        Map<String, String> ndbByFdc = new HashMap<>();
        for (var row : csv("sr_legacy_food.csv")) ndbByFdc.put(row.get(0), row.get(1));
        Map<String, String> units = new HashMap<>();
        for (var row : csv("measure_unit.csv")) units.put(row.get(0), row.get(1));

        List<Food> foods = new ArrayList<>();
        Map<String, Food> byNdb = new HashMap<>();
        for (var row : csv("food.csv")) {
            var values = nutrients.get(row.get(0));
            if (values == null || values[0] == null) throw new IllegalStateException("No energy for " + row);
            Food food = new Food(row.get(0), ndbByFdc.get(row.get(0)), row.get(2), categories.get(row.get(3)), values);
            foods.add(food);
            byNdb.put(food.ndb(), food);
        }
        foods.sort(Comparator.comparing(f -> Integer.parseInt(f.ndb())));

        Map<String, Bg> bg = bulgarianNames(byNdb);
        Map<String, List<Portion>> portions = portions(units, byNdb, foods);
        writeMigration(foods, bg, portions);
        writeExtraFoods(byNdb);
    }

    // ---- USDA data ----

    static Map<String, BigDecimal[]> nutrients() throws IOException {
        Map<String, BigDecimal[]> result = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(RAW.resolve("food_nutrient.csv"), StandardCharsets.UTF_8)) {
            reader.readLine();
            for (String line; (line = reader.readLine()) != null; ) {
                var row = parse(line);
                int index = switch (row.get(2)) { case "1008" -> 0; case "1003" -> 1; case "1005" -> 2; case "1004" -> 3; default -> -1; };
                if (index >= 0) result.computeIfAbsent(row.get(1), k -> new BigDecimal[4])[index] = new BigDecimal(row.get(3));
            }
        }
        return result;
    }

    static Map<String, Bg> bulgarianNames(Map<String, Food> byNdb) throws IOException {
        Map<String, Bg> result = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (String line : Files.readAllLines(Path.of("tools/usda/bg-names.txt"), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] parts = line.split("\\|", 4);
            if (parts.length != 4) throw new IllegalStateException("Bad line: " + line);
            Food food = byNdb.get(parts[0].strip());
            if (food == null) throw new IllegalStateException("Unknown NDB number: " + line);
            if (!food.description().equals(parts[3].strip()))
                throw new IllegalStateException("Description mismatch for " + parts[0] + ": USDA says '" + food.description() + "'");
            if (result.containsKey(food.ndb())) throw new IllegalStateException("Duplicate NDB number: " + line);
            if (!names.add(parts[1].strip().toLowerCase(Locale.ROOT))) throw new IllegalStateException("Duplicate Bulgarian name: " + line);
            result.put(food.ndb(), new Bg(parts[1].strip(), parts[2].strip()));
        }
        return result;
    }

    static Map<String, List<Portion>> portions(Map<String, String> units, Map<String, Food> byNdb, List<Food> foods) throws IOException {
        Map<String, String> ndbByFdc = new HashMap<>();
        for (Food food : foods) ndbByFdc.put(food.fdcId(), food.ndb());
        Map<String, List<String[]>> rows = new HashMap<>();
        for (var row : csv("food_portion.csv")) {
            // id, fdc_id, seq_num, amount, measure_unit_id, portion_description, modifier, gram_weight
            if (row.get(7).isBlank()) continue;
            rows.computeIfAbsent(row.get(1), k -> new ArrayList<>()).add(row.toArray(String[]::new));
        }
        Map<String, List<Portion>> result = new HashMap<>();
        rows.forEach((fdc, list) -> {
            list.sort(Comparator.comparingInt(r -> Integer.parseInt(r[2].isBlank() ? "0" : r[2])));
            Food food = byNdb.get(ndbByFdc.get(fdc));
            for (String[] r : list) {
                String unit = "9999".equals(r[4]) ? "" : units.getOrDefault(r[4], "");
                String modifier = (unit + " " + (r[6].isBlank() ? r[5] : r[6])).strip();
                if (modifier.isEmpty() || WEIGHT_ONLY.contains(modifier.toLowerCase(Locale.ROOT))) continue;
                BigDecimal amount = r[3].isBlank() ? BigDecimal.ONE : new BigDecimal(r[3]);
                String labelEn = (amount.stripTrailingZeros().toPlainString() + " " + modifier);
                if (labelEn.length() > 150) labelEn = labelEn.substring(0, 150);
                result.computeIfAbsent(food.ndb(), k -> new ArrayList<>())
                        .add(new Portion(labelEn, PortionLabels.bulgarian(amount, modifier, food.category()), new BigDecimal(r[7]).setScale(2, RoundingMode.HALF_UP)));
            }
        });
        return result;
    }

    // ---- Migration ----

    static void writeMigration(List<Food> foods, Map<String, Bg> bg, Map<String, List<Portion>> portions) throws IOException {
        StringBuilder sql = new StringBuilder();
        sql.append("-- Food catalog from USDA FoodData Central, SR Legacy (April 2018). Public domain (CC0 1.0).\n")
           .append("-- https://fdc.nal.usda.gov/download-datasets  Generated by tools/UsdaFoodImport.java on ").append(LocalDate.now())
           .append("; do not edit by hand.\n")
           .append("-- Bulgarian names and synonyms: tools/usda/bg-names.txt. Values are per 100 g; carbohydrate is \"by difference\".\n\n");
        sql.append("""
                CREATE TABLE food_catalog (
                    id BIGINT NOT NULL AUTO_INCREMENT,
                    source VARCHAR(40) NOT NULL,
                    source_id VARCHAR(20) NOT NULL,
                    source_date DATE NOT NULL,
                    name_en VARCHAR(255) NOT NULL,
                    name_bg VARCHAR(150) NULL,
                    synonyms VARCHAR(500) NULL,
                    category VARCHAR(80) NULL,
                    kcal DECIMAL(7,2) NOT NULL,
                    protein DECIMAL(6,2) NOT NULL,
                    carbs DECIMAL(6,2) NOT NULL,
                    fat DECIMAL(6,2) NOT NULL,
                    PRIMARY KEY (id),
                    CONSTRAINT uq_food_catalog_source UNIQUE (source, source_id)
                );
                CREATE INDEX idx_food_catalog_name_bg ON food_catalog (name_bg);

                CREATE TABLE food_catalog_portions (
                    id BIGINT NOT NULL AUTO_INCREMENT,
                    food_id BIGINT NOT NULL,
                    label_en VARCHAR(150) NOT NULL,
                    label_bg VARCHAR(150) NULL,
                    grams DECIMAL(8,2) NOT NULL,
                    sort_order INT NOT NULL,
                    PRIMARY KEY (id),
                    CONSTRAINT fk_food_catalog_portions_food FOREIGN KEY (food_id) REFERENCES food_catalog (id) ON DELETE CASCADE
                );

                """);
        List<String> foodRows = new ArrayList<>(), portionRows = new ArrayList<>();
        long id = 0;
        for (Food food : foods) {
            id++;
            Bg names = bg.get(food.ndb());
            BigDecimal[] v = food.values();
            foodRows.add("(" + id + "," + text(SOURCE) + "," + text(food.ndb()) + ",'" + RELEASE + "'," + text(food.description()) + ","
                    + (names == null ? "NULL" : text(names.name())) + "," + (names == null || names.synonyms().isEmpty() ? "NULL" : text(names.synonyms())) + ","
                    + text(food.category()) + "," + number(v[0]) + "," + number(v[1]) + "," + number(v[2]) + "," + number(v[3]) + ")");
            int order = 0;
            for (Portion p : portions.getOrDefault(food.ndb(), List.of()))
                portionRows.add("(" + id + "," + text(p.labelEn()) + "," + (p.labelBg() == null ? "NULL" : text(p.labelBg())) + "," + p.grams().toPlainString() + "," + (++order) + ")");
        }
        inserts(sql, "INSERT INTO food_catalog (id,source,source_id,source_date,name_en,name_bg,synonyms,category,kcal,protein,carbs,fat) VALUES\n", foodRows);
        inserts(sql, "INSERT INTO food_catalog_portions (food_id,label_en,label_bg,grams,sort_order) VALUES\n", portionRows);
        Path out = Path.of("src/main/resources/db/migration/V41__food_catalog.sql");
        Files.writeString(out, sql, StandardCharsets.UTF_8);
        System.out.printf("%s: %d foods (%d with Bulgarian names), %d portions (%d in Bulgarian)%n", out, foods.size(), bg.size(),
                portionRows.size(), portionRows.stream().filter(r -> !r.contains(",NULL,")).count());
    }

    static void inserts(StringBuilder sql, String head, List<String> rows) {
        for (int i = 0; i < rows.size(); i += 400) {
            sql.append(head).append(String.join(",\n", rows.subList(i, Math.min(rows.size(), i + 400)))).append(";\n\n");
        }
    }

    static String text(String value) {
        return "'" + value.replace("\\", "\\\\").replace("'", "''") + "'";
    }

    static String number(BigDecimal value) {
        return value == null ? "0" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    // ---- Bulgarian dishes ----

    static void writeExtraFoods(Map<String, Food> byNdb) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode input = mapper.readTree(Path.of("tools/usda/extra-foods-recipes.json").toFile());
        Map<String, JsonNode> recipes = new LinkedHashMap<>();
        for (JsonNode food : input.get("foods")) {
            if (recipes.put(food.get("code").asText(), food) != null) throw new IllegalStateException("Duplicate code " + food.get("code"));
        }
        Map<String, BigDecimal[]> computed = new HashMap<>();
        Map<String, String> sources = new HashMap<>();
        ArrayNode out = mapper.createArrayNode();
        for (JsonNode recipe : recipes.values()) {
            String code = recipe.get("code").asText();
            BigDecimal[] per100 = compute(code, recipes, byNdb, computed, sources, new HashSet<>());
            ObjectNode node = out.addObject();
            node.put("code", code);
            node.put("name", recipe.get("name").asText());
            node.set("synonyms", recipe.get("synonyms"));
            node.put("category", recipe.get("category").asText());
            ObjectNode values = node.putObject("per100g");
            values.put("kcal", per100[0].setScale(0, RoundingMode.HALF_UP));
            values.put("protein", per100[1].setScale(1, RoundingMode.HALF_UP));
            values.put("carbs", per100[2].setScale(1, RoundingMode.HALF_UP));
            values.put("fat", per100[3].setScale(1, RoundingMode.HALF_UP));
            node.set("portions", recipe.get("portions"));
            node.put("source", sources.get(code));
            if (recipe.has("note")) node.put("note", recipe.get("note").asText());
            node.put("sourceDate", RELEASE);
        }
        ObjectNode root = mapper.createObjectNode();
        root.put("_comment", "Generated by tools/UsdaFoodImport.java from tools/usda/extra-foods-recipes.json and USDA SR Legacy (April 2018, CC0). Values per 100 g.");
        root.set("foods", out);
        Path file = Path.of("src/main/resources/content/extra-foods.json");
        Files.writeString(file, mapper.enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(root) + "\n", StandardCharsets.UTF_8);
        System.out.printf("%s: %d dishes and treats%n", file, out.size());
    }

    static BigDecimal[] compute(String code, Map<String, JsonNode> recipes, Map<String, Food> byNdb, Map<String, BigDecimal[]> computed,
                                Map<String, String> sources, Set<String> visiting) {
        if (computed.containsKey(code)) return computed.get(code);
        if (!visiting.add(code)) throw new IllegalStateException("Recipe cycle at " + code);
        JsonNode recipe = recipes.get(code);
        if (recipe == null) throw new IllegalStateException("Unknown recipe " + code);
        BigDecimal[] per100;
        if (recipe.has("analog")) {
            Food food = food(byNdb, recipe.get("analog").asText(), code);
            per100 = Arrays.stream(food.values()).map(v -> v == null ? BigDecimal.ZERO : v).toArray(BigDecimal[]::new);
            sources.put(code, "USDA SR Legacy (2018-04), най-близък аналог: NDB " + food.ndb() + " " + food.description());
        } else {
            BigDecimal[] total = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            List<String> parts = new ArrayList<>();
            for (JsonNode ingredient : recipe.get("ingredients")) {
                String ref = ingredient.get(0).asText();
                BigDecimal grams = new BigDecimal(ingredient.get(1).asText());
                BigDecimal[] values;
                if (ingredient.get(0).isNumber()) {
                    Food food = food(byNdb, ref, code);
                    values = food.values();
                    parts.add(grams.toPlainString() + " г NDB " + ref + " (" + food.description() + ")");
                } else {
                    values = compute(ref, recipes, byNdb, computed, sources, visiting);
                    parts.add(grams.toPlainString() + " г " + recipes.get(ref).get("name").asText());
                }
                for (int i = 0; i < 4; i++) {
                    BigDecimal v = values[i] == null ? BigDecimal.ZERO : values[i];
                    total[i] = total[i].add(v.multiply(grams).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
                }
            }
            BigDecimal yield = new BigDecimal(recipe.get("yield").asText());
            per100 = Arrays.stream(total).map(t -> t.multiply(BigDecimal.valueOf(100)).divide(yield, 6, RoundingMode.HALF_UP)).toArray(BigDecimal[]::new);
            sources.put(code, "Изчислено от съставките с USDA SR Legacy (2018-04); готово тегло " + yield.toPlainString() + " г: " + String.join("; ", parts));
        }
        visiting.remove(code);
        computed.put(code, per100);
        return per100;
    }

    static Food food(Map<String, Food> byNdb, String ndb, String code) {
        Food food = byNdb.get(ndb);
        if (food == null) throw new IllegalStateException("Unknown NDB " + ndb + " in recipe " + code);
        return food;
    }

    // ---- CSV ----

    static List<List<String>> csv(String file) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(RAW.resolve(file), StandardCharsets.UTF_8)) {
            reader.readLine();
            for (String line; (line = reader.readLine()) != null; ) if (!line.isBlank()) rows.add(parse(line));
        }
        return rows;
    }

    static List<String> parse(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { field.append('"'); i++; }
                else if (c == '"') quoted = false;
                else field.append(c);
            } else if (c == '"') quoted = true;
            else if (c == ',') { fields.add(field.toString()); field.setLength(0); }
            else field.append(c);
        }
        fields.add(field.toString());
        return fields;
    }

    /** Bulgarian labels for the common USDA household measures; anything else stays English only (label_bg NULL). */
    static final class PortionLabels {
        static final Map<String, String> UNITS = Map.ofEntries(
                Map.entry("cup", "чаша (240 мл)"), Map.entry("tbsp", "супена лъжица"), Map.entry("tablespoon", "супена лъжица"),
                Map.entry("tsp", "чаена лъжица"), Map.entry("teaspoon", "чаена лъжица"), Map.entry("fl oz", "течна унция (30 мл)"),
                Map.entry("serving", "порция"), Map.entry("nlea serving", "порция"), Map.entry("piece", "парче"), Map.entry("pieces", "парче"),
                Map.entry("large", "бр. голям"), Map.entry("medium", "бр. среден"), Map.entry("small", "бр. малък"),
                Map.entry("extra large", "бр. много голям"), Map.entry("jumbo", "бр. много голям"), Map.entry("extra small", "бр. много малък"),
                Map.entry("fillet", "филе"), Map.entry("steak", "пържола"), Map.entry("chop", "котлет"), Map.entry("fruit", "плод"),
                Map.entry("bar", "блокче"), Map.entry("cookie", "бисквита"), Map.entry("patty", "кюфте"), Map.entry("can", "консерва"),
                Map.entry("bottle", "бутилка"), Map.entry("can or bottle", "кен или бутилка"), Map.entry("packet", "пакетче"),
                Map.entry("package", "пакет"), Map.entry("container", "кутийка"), Map.entry("cracker", "крекер"), Map.entry("roll", "хлебче"),
                Map.entry("link", "бр."), Map.entry("leaf", "лист"), Map.entry("item", "бр."), Map.entry("unit", "бр."),
                Map.entry("sandwich", "сандвич"), Map.entry("pizza", "пица"), Map.entry("bag", "пакет"), Map.entry("strip", "лента"),
                Map.entry("scoop", "мерителна лъжичка"), Map.entry("cake", "бр."), Map.entry("pie", "бр."), Map.entry("biscuit", "бисквита"),
                Map.entry("jar", "буркан"), Map.entry("breast", "гърди"), Map.entry("drumstick", "долен бут"), Map.entry("wing", "крилце"),
                Map.entry("thigh", "горен бут"), Map.entry("clove", "скилидка"), Map.entry("head", "глава"), Map.entry("stalk", "стрък"),
                Map.entry("spear", "стрък"), Map.entry("wedge", "резен"), Map.entry("egg", "яйце"), Map.entry("whole", "цял"),
                Map.entry("muffin", "мъфин"), Map.entry("bun", "хлебче"), Map.entry("tortilla", "тортила"), Map.entry("bagel", "бейгъл"),
                Map.entry("doughnut", "поничка"), Map.entry("pancake", "палачинка"), Map.entry("waffle", "гофрета"), Map.entry("shrimp", "скарида"),
                Map.entry("olive", "маслина"), Map.entry("nut", "ядка"), Map.entry("kernel", "ядка"), Map.entry("berry", "зрънце"),
                Map.entry("grape", "зърно"), Map.entry("cherry", "череша"), Map.entry("date", "фурма"), Map.entry("fig", "смокиня"),
                Map.entry("apricot", "кайсия"), Map.entry("prune", "слива"), Map.entry("banana", "банан"), Map.entry("orange", "портокал"),
                Map.entry("lemon", "лимон"), Map.entry("lime", "лайм"), Map.entry("tomato", "домат"), Map.entry("pepper", "чушка"),
                Map.entry("onion", "глава лук"), Map.entry("potato", "картоф"), Map.entry("carrot", "морков"), Map.entry("cucumber", "краставица"),
                Map.entry("apple", "ябълка"), Map.entry("pear", "круша"), Map.entry("peach", "праскова"), Map.entry("plum", "слива"),
                Map.entry("avocado", "авокадо"), Map.entry("kiwi", "киви"), Map.entry("mango", "манго"));
        static final Map<String, String> DETAILS = Map.ofEntries(
                Map.entry("chopped", "нарязано"), Map.entry("chopped or diced", "нарязано"), Map.entry("diced", "на кубчета"),
                Map.entry("sliced", "на резени"), Map.entry("slices", "на резени"), Map.entry("shredded", "настъргано"),
                Map.entry("grated", "настъргано"), Map.entry("mashed", "пюре"), Map.entry("halves", "половинки"), Map.entry("cubes", "на кубчета"),
                Map.entry("crumbled", "натрошено"), Map.entry("cooked", "сготвено"), Map.entry("raw", "сурово"), Map.entry("whole", "цяло"),
                Map.entry("pitted", "без костилки"), Map.entry("packed", "натъпкано"), Map.entry("unpacked", "ненатъпкано"),
                Map.entry("melted", "разтопено"), Map.entry("drained", "отцедено"), Map.entry("boneless", "без кост"),
                Map.entry("excluding refuse", "без отпадък"), Map.entry("with skin", "с кожата"), Map.entry("without skin", "без кожа"));

        static String bulgarian(BigDecimal amount, String modifier, String category) {
            String text = modifier.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", " ").replaceAll("\\s+", " ").strip();
            String[] parts = text.split(",\\s*");
            String unit = unit(parts[0].strip(), category);
            if (unit == null) return null;
            StringBuilder label = new StringBuilder(quantity(amount)).append(' ').append(unit);
            for (int i = 1; i < parts.length; i++) {
                String detail = DETAILS.get(parts[i].strip());
                if (detail == null) return null;
                label.append(", ").append(detail);
            }
            return label.toString();
        }

        static String unit(String text, String category) {
            if (text.equals("slice") || text.equals("slices") || text.startsWith("slice ")) {
                if (!text.equals("slice") && !text.equals("slices")) return null;
                return "Baked Products".equals(category) ? "филия" : "резен";
            }
            return UNITS.get(text);
        }

        static String quantity(BigDecimal amount) {
            String plain = amount.stripTrailingZeros().toPlainString();
            return switch (plain) {
                case "0.5" -> "1/2"; case "0.25" -> "1/4"; case "0.75" -> "3/4"; case "0.33", "0.333" -> "1/3"; case "0.67", "0.667" -> "2/3";
                default -> plain.replace('.', ',');
            };
        }
    }
}
