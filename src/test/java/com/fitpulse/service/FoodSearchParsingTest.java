package com.fitpulse.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** One-line input of "+ Добави извън режима" and the Open Food Facts product mapping. */
class FoodSearchParsingTest {

    @Test void readsGramsMillilitresAndPiecesInAnyPosition() {
        assertParsed("мусака 350 г", "мусака", 350, FoodSearchService.Unit.GRAM);
        assertParsed("350гр мусака", "мусака", 350, FoodSearchService.Unit.GRAM);
        assertParsed("Баница 0,2 кг", "Баница", 200, FoodSearchService.Unit.GRAM);
        assertParsed("бира 0.5 л", "бира", 500, FoodSearchService.Unit.ML);
        assertParsed("330 мл кола", "кола", 330, FoodSearchService.Unit.ML);
        assertParsed("2 вафли", "вафли", 2, FoodSearchService.Unit.PIECE);
        assertParsed("кебапче x3", "кебапче", 3, FoodSearchService.Unit.PIECE);
        assertParsed("3 бр. кюфтета", "кюфтета", 3, FoodSearchService.Unit.PIECE);
        // A word starting with a unit letter is not a unit: "2 гофрети" means two pieces.
        assertParsed("2 гофрети", "гофрети", 2, FoodSearchService.Unit.PIECE);

        var none = FoodSearchService.Quantity.parse("шопска салата");
        assertThat(none.quantity()).isNull();
        assertThat(none.text()).isEqualTo("шопска салата");
        // Implausible amounts are ignored rather than guessed.
        assertThat(FoodSearchService.Quantity.parse("вафла 900").quantity()).isNull();
        assertThat(FoodSearchService.Quantity.parse("ориз 9000 г").quantity()).isNull();
    }

    @Test void stemsMatchSingularAndPluralForms() {
        assertThat(score("вафли", "Вафла")).isPositive();
        assertThat(score("кебапчета", "Кебапче")).isPositive();
        assertThat(score("яйца", "Яйце")).isPositive();
        assertThat(score("шопска", "Шопска салата")).isPositive();
        assertThat(score("мусака", "Мусака")).isGreaterThan(score("мусака", "Мусака с тиквички"));
        assertThat(score("банан", "Мусака")).isZero();
    }

    @Test void piecesUseThePiecePortionOrTheFirstOne() {
        var pieces = new FoodSearchService.Quantity(2, FoodSearchService.Unit.PIECE);
        assertThat(FoodSearchService.grams(pieces, List.of(new FoodSearchService.Portion("1 порция", 200, false),
                new FoodSearchService.Portion("1 бр.", 35, true)))).isEqualTo(70);
        assertThat(FoodSearchService.grams(pieces, List.of(new FoodSearchService.Portion("1 чаша", 240, false)))).isEqualTo(480);
        assertThat(FoodSearchService.grams(pieces, List.of())).isNull();
        assertThat(FoodSearchService.grams(null, List.of())).isNull();
    }

    @Test void mapsAnOpenFoodFactsProductPer100GramsWithItsServing() throws Exception {
        var json = new ObjectMapper().readTree("""
                {"status":1,"product":{"product_name":"Вафла Боровец","brands":"Победа, Мондел",
                 "serving_quantity":"30","serving_size":"30 g","product_quantity":"50",
                 "nutriments":{"energy-kcal_100g":535,"proteins_100g":6.1,"carbohydrates_100g":58.4,"fat_100g":30.2}}}""");
        var food = OpenFoodFactsClient.parse("3800001234567", json).orElseThrow();
        assertThat(food.key()).isEqualTo("off:3800001234567");
        assertThat(food.name()).isEqualTo("Вафла Боровец – Победа");
        assertThat(food.source()).isEqualTo("Open Food Facts");
        assertThat(food.per100g()).isEqualTo(new FoodSearchService.Per100(535, 6.1, 58.4, 30.2));
        assertThat(food.portions()).extracting(FoodSearchService.Portion::grams).containsExactly(30.0, 50.0);

        // Energy only in kJ is converted; unknown products and products without energy are not offered.
        var kj = new ObjectMapper().readTree("{\"status\":1,\"product\":{\"product_name\":\"X\",\"nutriments\":{\"energy_100g\":418.4}}}");
        assertThat(OpenFoodFactsClient.parse("12345678", kj).orElseThrow().per100g().kcal()).isEqualTo(100);
        assertThat(OpenFoodFactsClient.parse("12345678", new ObjectMapper().readTree("{\"status\":0}"))).isEmpty();
        assertThat(OpenFoodFactsClient.parse("12345678", new ObjectMapper().readTree("{\"status\":1,\"product\":{\"nutriments\":{}}}"))).isEmpty();
        assertThat(OpenFoodFactsClient.isBarcode("3800001234567")).isTrue();
        assertThat(OpenFoodFactsClient.isBarcode("12ab")).isFalse();
    }

    private static void assertParsed(String input, String text, double amount, FoodSearchService.Unit unit) {
        var parsed = FoodSearchService.Quantity.parse(input);
        assertThat(parsed.text()).as(input).isEqualTo(text);
        assertThat(parsed.quantity()).as(input).isEqualTo(new FoodSearchService.Quantity(amount, unit));
    }

    private static int score(String query, String name) {
        String text = FoodSearchService.normalize(query);
        return FoodSearchService.score(text, FoodSearchService.stems(text), name, List.of());
    }
}
