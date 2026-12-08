package com.fitpulse.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Display helpers for the replacement cards: rounded differences and the 5% rule for highlighting.
 */
@Component("replacementView")
public class ReplacementView {
    static final double TOLERANCE = 0.05;
    public static final List<String> KEYS = List.of("calories", "protein", "carbs", "fat");

    public record Deviation(String key, long percent) {
        public String signedPercent() {
            return (percent > 0 ? "+" : "−") + Math.abs(percent) + "%";
        }
    }

    public List<String> keys() {
        return KEYS;
    }

    public long rounded(MealReplacementFit.Values values, String key) {
        return Math.round(value(values, key));
    }

    /** "+35", "−4" or "±0", using whole kilocalories and grams. */
    public String delta(MealReplacementFit.Values after, MealReplacementFit.Values before, String key) {
        long change = Math.round(value(after, key) - value(before, key));
        if (change == 0) return "±0";
        return (change > 0 ? "+" : "−") + Math.abs(change);
    }

    /** True only when the visible difference is non-zero and larger than 5% of the reference value. */
    public boolean off(MealReplacementFit.Values after, MealReplacementFit.Values reference, String key) {
        double base = value(reference, key);
        double change = value(after, key) - base;
        if (Math.round(change) == 0) return false;
        return base <= 0 || Math.abs(change) > base * TOLERANCE;
    }

    /** Daily values that end more than 5% away from the target; empty means the day stays on target. */
    public List<Deviation> dayDeviations(MealReplacementFit.Values day, MealReplacementFit.Values target) {
        List<Deviation> result = new ArrayList<>();
        if (day == null || target == null) return result;
        for (String key : KEYS) {
            double goal = value(target, key);
            if (goal <= 0) continue;
            double ratio = (value(day, key) - goal) / goal;
            if (Math.abs(ratio) > TOLERANCE) result.add(new Deviation(key, Math.round(ratio * 100)));
        }
        return result;
    }

    static double value(MealReplacementFit.Values values, String key) {
        return switch (key) {
            case "calories" -> values.calories();
            case "protein" -> values.protein();
            case "carbs" -> values.carbs();
            case "fat" -> values.fat();
            default -> throw new IllegalArgumentException("Unknown nutrient: " + key);
        };
    }
}
