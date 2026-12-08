package com.fitpulse.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Packaged products by barcode from Open Food Facts (open data, ODbL; no API key).
 * https://openfoodfacts.github.io/openfoodfacts-server/api/ — one product read per user action.
 */
@Component
public class OpenFoodFactsClient {
    public static final String SOURCE = "Open Food Facts";
    private static final Logger log = LoggerFactory.getLogger(OpenFoodFactsClient.class);
    private static final String FIELDS = "code,product_name,product_name_bg,brands,nutriments,serving_quantity,serving_size,product_quantity";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ObjectMapper mapper;

    public OpenFoodFactsClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public static boolean isBarcode(String text) {
        return text != null && text.matches("\\d{8,14}");
    }

    /** Empty when the product is unknown, has no energy value or the service cannot be reached. */
    public Optional<FoodSearchService.Food> product(String barcode) {
        if (!isBarcode(barcode)) return Optional.empty();
        var request = HttpRequest.newBuilder(URI.create("https://world.openfoodfacts.org/api/v2/product/" + barcode + ".json?fields=" + FIELDS))
                .timeout(Duration.ofSeconds(6))
                .header("User-Agent", "FitPulse/1.0 (fitness web app)")
                .header("Accept", "application/json").GET().build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) return Optional.empty();
                return parse(barcode, mapper.readTree(body));
            }
        } catch (IOException e) {
            log.info("Open Food Facts is not reachable: {}", e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    static Optional<FoodSearchService.Food> parse(String barcode, JsonNode root) {
        JsonNode product = root.path("product");
        if (root.path("status").asInt(0) != 1 || product.isMissingNode()) return Optional.empty();
        JsonNode n = product.path("nutriments");
        double kcal = n.path("energy-kcal_100g").asDouble(Double.NaN);
        if (Double.isNaN(kcal) && n.has("energy_100g")) kcal = n.path("energy_100g").asDouble() / 4.184;
        if (Double.isNaN(kcal) || kcal < 0 || kcal > 950) return Optional.empty();
        String name = text(product, "product_name_bg");
        if (name == null) name = text(product, "product_name");
        if (name == null) name = "Продукт " + barcode;
        String brand = text(product, "brands");
        if (brand != null) brand = brand.split(",")[0].strip();
        var portions = new ArrayList<FoodSearchService.Portion>();
        double serving = product.path("serving_quantity").asDouble(0);
        if (serving > 0 && serving <= 2000) {
            String label = text(product, "serving_size");
            portions.add(new FoodSearchService.Portion(label == null ? "1 порция" : "1 порция (" + label + ")", round(serving), true));
        }
        double pack = product.path("product_quantity").asDouble(0);
        if (pack > 0 && pack <= 3000 && Math.abs(pack - serving) > 0.5) {
            portions.add(new FoodSearchService.Portion("цялата опаковка", round(pack), false));
        }
        var per100 = new FoodSearchService.Per100(round(kcal), macro(n, "proteins_100g"), macro(n, "carbohydrates_100g"), macro(n, "fat_100g"));
        String fullName = brand == null || name.toLowerCase().contains(brand.toLowerCase()) ? name : name + " – " + brand;
        if (fullName.length() > 150) fullName = fullName.substring(0, 150);
        return Optional.of(new FoodSearchService.Food("off:" + barcode, fullName, barcode, SOURCE, per100, List.copyOf(portions), null));
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asText("").strip();
        return value.isEmpty() ? null : value;
    }

    private static double macro(JsonNode nutriments, String field) {
        double value = nutriments.path(field).asDouble(0);
        return value < 0 || value > 100 ? 0 : round(value);
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
