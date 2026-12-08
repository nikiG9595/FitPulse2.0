package com.fitpulse.service;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class UsdaCategoriesTest {
    private static final Locale BG = Locale.forLanguageTag("bg");

    @Test void usdaCategoriesAreShownInBulgarian() {
        assertThat(UsdaCategories.label("Fats and Oils", BG)).isEqualTo("Мазнини");
        assertThat(UsdaCategories.label("Pork Products", BG)).isEqualTo("Свинско месо");
    }

    @Test void englishKeepsTheOriginalAndUnknownOrBlankCategoriesAreSafe() {
        assertThat(UsdaCategories.label("Fats and Oils", Locale.ENGLISH)).isEqualTo("Fats and Oils");
        assertThat(UsdaCategories.label("Something New", BG)).isEqualTo("Something New");
        assertThat(UsdaCategories.label(" ", BG)).isNull();
        assertThat(UsdaCategories.label(null, BG)).isNull();
    }
}
