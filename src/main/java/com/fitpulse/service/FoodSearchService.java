package com.fitpulse.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitpulse.model.entity.FoodCatalogItem;
import com.fitpulse.model.entity.FoodCatalogPortion;
import com.fitpulse.repository.FoodCatalogRepository;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds foods for "+ Добави извън режима" from one line such as "мусака 350 г" or "2 вафли":
 * first the Bulgarian dishes of content/extra-foods.json, then the USDA catalog (V41) by Bulgarian name and synonyms.
 * Meal replacements do not use this; they stay with content/foods.json.
 */
@Service
public class FoodSearchService {
    static final int LIMIT = 8;
    public static final String EXTRA_SOURCE = "FitPulse ястия (по USDA SR Legacy)";
    public static final String USDA_SOURCE = "USDA FoodData Central, SR Legacy";

    private final FoodCatalogRepository catalog;
    private final List<ExtraFood> extraFoods;

    public FoodSearchService(FoodCatalogRepository catalog, ObjectMapper mapper) {
        this.catalog = catalog;
        try (var stream = new ClassPathResource("content/extra-foods.json").getInputStream()) {
            this.extraFoods = List.copyOf(mapper.readValue(stream, ExtraFoods.class).foods());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read content/extra-foods.json", e);
        }
    }

    @Transactional(readOnly = true)
    public SearchResult search(String input) {
        var parsed = Quantity.parse(input);
        String text = normalize(parsed.text());
        if (text.length() < 2) return new SearchResult(parsed.text(), parsed.quantity(), List.of());
        List<String> stems = stems(text);
        var results = new ArrayList<Food>();

        extraFoods.stream()
                .map(food -> Map.entry(food, score(text, stems, food.name(), food.synonyms())))
                .filter(match -> match.getValue() > 0)
                .sorted(Map.Entry.<ExtraFood, Integer>comparingByValue().reversed()
                        .thenComparing(match -> match.getKey().name().length()))
                .limit(LIMIT)
                .forEach(match -> results.add(food(match.getKey(), parsed.quantity())));

        if (results.size() < LIMIT) {
            String longest = stems.stream().max(Comparator.comparingInt(String::length)).orElse(text);
            catalog.findBulgarianContaining(longest).stream()
                    .map(food -> Map.entry(food, score(text, stems, food.getNameBg(), synonyms(food.getSynonyms()))))
                    .filter(match -> match.getValue() > 0)
                    .sorted(Map.Entry.<FoodCatalogItem, Integer>comparingByValue().reversed()
                            .thenComparing(match -> match.getKey().getNameBg().length()))
                    .limit(LIMIT - results.size())
                    .forEach(match -> results.add(food(match.getKey(), match.getKey().getNameBg(), parsed.quantity())));
        }
        if (results.isEmpty() && text.matches("[a-z0-9 ]+")) {
            catalog.findEnglishContaining(text, PageRequest.of(0, LIMIT))
                    .forEach(food -> results.add(food(food, food.getNameEn(), parsed.quantity())));
        }
        return new SearchResult(parsed.text(), parsed.quantity(), results);
    }

    /** A food from content/extra-foods.json by its code (for "Скорошни" and tests). */
    public Optional<ExtraFood> extraFood(String code) {
        return extraFoods.stream().filter(food -> food.code().equals(code)).findFirst();
    }

    private static Food food(ExtraFood food, Quantity quantity) {
        var portions = food.portions().stream().map(p -> new Portion(p.label(), p.grams(), p.piece())).toList();
        return new Food("extra:" + food.code(), food.name(), food.category(), EXTRA_SOURCE,
                new Per100(food.per100g().kcal(), food.per100g().protein(), food.per100g().carbs(), food.per100g().fat()),
                portions, grams(quantity, portions));
    }

    private static Food food(FoodCatalogItem food, String name, Quantity quantity) {
        var portions = new ArrayList<Portion>();
        boolean piece = false;
        for (FoodCatalogPortion portion : food.getPortions()) {
            String label = portion.getLabelBg() != null ? portion.getLabelBg() : portion.getLabelEn();
            boolean isPiece = !piece && (label.startsWith("1 бр") || label.matches("(?i)1 (large|medium|small|piece|slice|cookie|bar|egg).*"));
            piece |= isPiece;
            portions.add(new Portion(label, portion.getGrams().doubleValue(), isPiece));
            if (portions.size() == 6) break;
        }
        return new Food("usda:" + food.getSourceId(), name, food.getNameEn(), USDA_SOURCE,
                new Per100(food.getKcal().doubleValue(), food.getProtein().doubleValue(), food.getCarbs().doubleValue(), food.getFat().doubleValue()),
                portions, grams(quantity, portions));
    }

    /** Grams for the typed quantity: grams/ml as written (1 ml ≈ 1 g), pieces times the piece portion (or the first portion). */
    static Double grams(Quantity quantity, List<Portion> portions) {
        if (quantity == null) return null;
        if (quantity.unit() != Unit.PIECE) return quantity.amount();
        var piece = portions.stream().filter(Portion::piece).findFirst().or(() -> portions.stream().findFirst());
        return piece.map(p -> Math.round(quantity.amount() * p.grams() * 10) / 10.0).orElse(null);
    }

    private static List<String> synonyms(String text) {
        if (text == null || text.isBlank()) return List.of();
        return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /** 0 = no match. Every typed word must match a word of the name or of one synonym; the name ranks above synonyms. */
    static int score(String text, List<String> queryStems, String name, List<String> synonyms) {
        int best = phraseScore(text, queryStems, normalize(name));
        if (best > 0) best += 5;
        for (String synonym : synonyms) best = Math.max(best, phraseScore(text, queryStems, normalize(synonym)));
        return best;
    }

    private static int phraseScore(String text, List<String> queryStems, String phrase) {
        if (phrase.equals(text)) return 100;
        List<String> words = stems(phrase);
        for (String query : queryStems) {
            if (words.stream().noneMatch(word -> word.startsWith(query) || (word.length() >= 3 && query.startsWith(word)))) return 0;
        }
        if (words.size() == queryStems.size()) return 80;
        return words.getFirst().startsWith(queryStems.getFirst()) ? 60 : 40;
    }

    static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replace('ё', 'е').replace('ѝ', 'и')
                .replaceAll("[^\\p{L}\\p{Nd}]+", " ").strip();
    }

    private static final List<String> ENDINGS = List.of("ите", "ата", "ята", "ове", "ета", "еве", "ия", "ът", "та", "те", "то",
            "а", "я", "и", "е", "о", "у", "ъ", "s");

    /** Simple Bulgarian stemming so that "вафли" finds "вафла" and "кебапчета" finds "кебапче". */
    static List<String> stems(String normalized) {
        var result = new ArrayList<String>();
        for (String word : normalized.split(" ")) {
            if (word.isEmpty()) continue;
            String stem = word;
            for (String ending : ENDINGS) {
                if (word.length() - ending.length() >= 3 && word.endsWith(ending)) {
                    stem = word.substring(0, word.length() - ending.length());
                    break;
                }
            }
            result.add(stem);
        }
        return result;
    }

    public enum Unit { GRAM, ML, PIECE }

    /** An amount typed together with the food: "350 г", "0,5 л", "2" (pieces). */
    public record Quantity(double amount, Unit unit) {
        private static final Pattern AMOUNT = Pattern.compile(
                "(?iu)(?:^|\\s)(?:[xх]\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(кг|kg|килограма?|гр|грама?|г|gr|g|мл|ml|милилитра?|л|l|литра?|бр|броя?|бройки|pcs|x|х)?\\.?(?=\\s|$)");

        public static Parsed parse(String input) {
            String line = input == null ? "" : input.strip();
            if (line.length() > 120) line = line.substring(0, 120);
            Matcher matcher = AMOUNT.matcher(line);
            if (!matcher.find()) return new Parsed(line, null);
            double amount;
            try {
                amount = Double.parseDouble(matcher.group(1).replace(',', '.'));
            } catch (NumberFormatException e) {
                return new Parsed(line, null);
            }
            String unit = matcher.group(2) == null ? "" : matcher.group(2).toLowerCase(Locale.ROOT);
            Quantity quantity = switch (unit) {
                case "кг", "kg", "килограм", "килограма" -> new Quantity(amount * 1000, Unit.GRAM);
                case "г", "гр", "грам", "грама", "g", "gr" -> new Quantity(amount, Unit.GRAM);
                case "мл", "ml", "милилитър", "милилитра" -> new Quantity(amount, Unit.ML);
                case "л", "l", "литър", "литра" -> new Quantity(amount * 1000, Unit.ML);
                default -> new Quantity(amount, Unit.PIECE);
            };
            if (quantity.amount() <= 0 || quantity.amount() > 5000 || (quantity.unit() == Unit.PIECE && quantity.amount() > 50)) {
                return new Parsed(line, null);
            }
            String text = (line.substring(0, matcher.start()) + " " + line.substring(matcher.end())).replaceAll("\\s+", " ").strip();
            return new Parsed(text, quantity);
        }
    }

    public record Parsed(String text, Quantity quantity) {}

    public record Per100(double kcal, double protein, double carbs, double fat) {}

    public record Portion(String label, double grams, boolean piece) {}

    /** key: extra:&lt;code&gt;, usda:&lt;NDB&gt; or off:&lt;barcode&gt;; grams: for the typed quantity, or null. */
    public record Food(String key, String name, String detail, String source, Per100 per100g, List<Portion> portions, Double grams) {}

    public record SearchResult(String text, Quantity quantity, List<Food> results) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExtraFoods(List<ExtraFood> foods) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExtraFood(String code, String name, List<String> synonyms, String category, Per100 per100g,
                            List<ExtraPortion> portions, String source, String sourceDate) {
        public ExtraFood {
            synonyms = synonyms == null ? List.of() : synonyms;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExtraPortion(String label, double grams, boolean piece) {}
}
