package com.fitpulse.service;

import com.fitpulse.config.ProgramCovers;
import com.fitpulse.config.UiText;
import com.fitpulse.model.dto.WeeklyMenu;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReplacementNamesTest {
    @AfterEach void reset() { LocaleContextHolder.resetLocaleContext(); }

    @Test void namesDifferingOnlyInCaseOrSingularPluralAreTheSame() {
        assertThat(MealReplacementService.nameKey("Яйца")).isEqualTo(MealReplacementService.nameKey("яйце"));
        assertThat(MealReplacementService.nameKey("Омлет с печурки и домати"))
                .isEqualTo(MealReplacementService.nameKey("омлет с печурка и домат"));
        assertThat(MealReplacementService.nameKey("Пилешко с ориз")).isNotEqualTo(MealReplacementService.nameKey("Пуешко с ориз"));
    }

    @Test void ofTheSameNameKeepsTheOptionClosestInCalories() {
        var far = option("a", 900);
        var close = option("b", 510);
        var other = option("c", 300);
        var kept = MealReplacementService.distinctByName(List.of(far, close, other),
                Map.of("a", "яйц", "b", "яйц", "c", "овесен"), 500);
        assertThat(kept).extracting(MealReplacementService.Option::code).containsExactly("b", "c");
    }

    @Test void gramsAreWholeAndCountedFoodsShowPieces() {
        var source = new ResourceBundleMessageSource();
        source.setBasenames("messages");
        source.setDefaultEncoding("UTF-8");
        var text = new UiText(source);
        LocaleContextHolder.setLocale(Locale.forLanguageTag("bg"));
        assertThat(text.quantity(new WeeklyMenu.Ingredient("Яйца", 110, "", 13, 10, 1, "food-016"))).isEqualTo("2 бр. (110 г)");
        assertThat(text.quantity(new WeeklyMenu.Ingredient("Ориз", 72.6, "", 7, 1, 78, "food-008"))).isEqualTo("73 г");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(text.quantity(new WeeklyMenu.Ingredient("Eggs", 40, "", 13, 10, 1, "food-016"))).isEqualTo("1 pcs (40 g)");
    }

    @Test void programCoverFilesAreNamedByTransliteratedProgramName() {
        assertThat(ProgramCovers.slug("Сила с щанга 4 дни")).isEqualTo("sila-s-shtanga-4-dni");
        assertThat(ProgramCovers.slug("Бутане, дърпане, крака 6 дни")).isEqualTo("butane-darpane-kraka-6-dni");
        assertThat(ProgramCovers.slug("От 0 до 5 км бягане 8 седмици")).isEqualTo("ot-0-do-5-km-byagane-8-sedmitsi");
    }

    private static MealReplacementService.Option option(String code, double calories) {
        var values = new MealReplacementFit.Values(calories, 0, 0, 0);
        return new MealReplacementService.Option(code, code, null, values, values, 0, null, true);
    }
}
