package com.fitpulse.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReplacementViewTest {
    private final ReplacementView view = new ReplacementView();

    private static MealReplacementFit.Values values(double protein, double carbs, double fat) {
        return MealReplacementFit.Values.of(protein, carbs, fat);
    }

    @Test
    void deltaIsRoundedWithSignAndZeroIsNeutral() {
        var before = values(30, 50, 10);
        assertThat(view.delta(values(34, 50, 10), before, "protein")).isEqualTo("+4");
        assertThat(view.delta(values(26, 50, 10), before, "protein")).isEqualTo("−4");
        assertThat(view.delta(values(30.3, 50, 10), before, "protein")).isEqualTo("±0");
        assertThat(view.rounded(before, "calories")).isEqualTo(Math.round(before.calories()));
    }

    @Test
    void onlyChangesAboveFivePercentAreHighlighted() {
        var before = values(40, 50, 10);
        assertThat(view.off(values(42, 50, 10), before, "protein")).isFalse();   // exactly 5%
        assertThat(view.off(values(43, 50, 10), before, "protein")).isTrue();    // 7.5%
        assertThat(view.off(values(40, 50, 10.4), before, "fat")).isFalse();     // 4%, rounds to ±0
        assertThat(view.off(values(40, 0, 10), values(40, 0, 10), "carbs")).isFalse();
        assertThat(view.off(values(40, 3, 10), values(40, 0, 10), "carbs")).isTrue();
    }

    @Test
    void dayStaysOnTargetWithinFivePercentAndReportsEachDeviation() {
        var target = values(150, 200, 60);
        assertThat(view.dayDeviations(values(155, 195, 61), target)).isEmpty();
        var deviations = view.dayDeviations(values(170, 200, 50), target);
        // 1930 vs 1940 kcal stays within 5%; protein and fat do not.
        assertThat(deviations).extracting(ReplacementView.Deviation::key).containsExactly("protein", "fat");
        assertThat(deviations.get(0).signedPercent()).isEqualTo("+13%");
        assertThat(deviations.get(1).signedPercent()).isEqualTo("−17%");
    }
}
