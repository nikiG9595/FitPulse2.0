package com.fitpulse.service;

import java.util.Locale;
import java.util.Map;

/** Bulgarian names of the USDA FoodData Central (SR Legacy) food categories shown under search results. */
public final class UsdaCategories {
    private static final Map<String, String> BULGARIAN = Map.ofEntries(
            Map.entry("Dairy and Egg Products", "Млечни продукти и яйца"),
            Map.entry("Spices and Herbs", "Подправки и билки"),
            Map.entry("Baby Foods", "Бебешки храни"),
            Map.entry("Fats and Oils", "Мазнини"),
            Map.entry("Poultry Products", "Птиче месо"),
            Map.entry("Soups, Sauces, and Gravies", "Супи и сосове"),
            Map.entry("Sausages and Luncheon Meats", "Колбаси и колбасни изделия"),
            Map.entry("Breakfast Cereals", "Зърнени закуски"),
            Map.entry("Fruits and Fruit Juices", "Плодове и сокове"),
            Map.entry("Pork Products", "Свинско месо"),
            Map.entry("Vegetables and Vegetable Products", "Зеленчуци"),
            Map.entry("Nut and Seed Products", "Ядки и семена"),
            Map.entry("Beef Products", "Говеждо месо"),
            Map.entry("Beverages", "Напитки"),
            Map.entry("Finfish and Shellfish Products", "Риба и морски дарове"),
            Map.entry("Legumes and Legume Products", "Бобови храни"),
            Map.entry("Lamb, Veal, and Game Products", "Агнешко, телешко и дивеч"),
            Map.entry("Baked Products", "Хлебни и тестени изделия"),
            Map.entry("Sweets", "Сладкиши и захарни изделия"),
            Map.entry("Cereal Grains and Pasta", "Зърнени храни и паста"),
            Map.entry("Fast Foods", "Бързо хранене"),
            Map.entry("Meals, Entrees, and Side Dishes", "Готови ястия и гарнитури"),
            Map.entry("Snacks", "Снаксове"),
            Map.entry("American Indian/Alaska Native Foods", "Традиционни северноамерикански храни"),
            Map.entry("Restaurant Foods", "Ресторантски ястия"),
            Map.entry("Branded Food Products Database", "Марков продукт"),
            Map.entry("Quality Control Materials", "Контролни образци"),
            Map.entry("Alcoholic Beverages", "Алкохолни напитки"));

    private UsdaCategories() {}

    /** The category in the user's language; an unknown category stays as it is, a missing one gives null. */
    public static String label(String category, Locale locale) {
        if (category == null || category.isBlank()) return null;
        if (locale != null && "en".equals(locale.getLanguage())) return category;
        return BULGARIAN.getOrDefault(category.strip(), category);
    }
}
