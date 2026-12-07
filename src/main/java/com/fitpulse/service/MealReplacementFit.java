package com.fitpulse.service;

import com.fitpulse.model.dto.WeeklyMenu;
import com.fitpulse.model.dto.WeeklyMenu.Ingredient;
import com.fitpulse.model.dto.WeeklyMenu.Meal;
import com.fitpulse.model.enums.FitnessGoal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class MealReplacementFit {
    record Values(double calories, double protein, double carbs, double fat) {
        static Values of(Meal meal) { return of(meal.protein(), meal.carbs(), meal.fat()); }
        static Values of(WeeklyMenu.Day day) { return of(day.protein(), day.carbs(), day.fat()); }
        static Values of(double protein, double carbs, double fat) {
            return new Values(4 * protein + 4 * carbs + 9 * fat, protein, carbs, fat);
        }
        Values plus(Values b) {
            return of(protein + b.protein, carbs + b.carbs, fat + b.fat);
        }
        Values minus(Values b) {
            return of(protein - b.protein, carbs - b.carbs, fat - b.fat);
        }
    }

    record Fit(Meal meal, double score) {}

    private final Values before;
    private final Values restOfDay;
    private final Values target;
    private final boolean lowCarb;
    private final boolean muscle;

    MealReplacementFit(Meal before, WeeklyMenu.Day day, Values target, FitnessGoal goal, boolean lowCarb) {
        this.before = Values.of(before);
        this.restOfDay = Values.of(day).minus(this.before);
        this.target = target;
        this.lowCarb = lowCarb;
        this.muscle = goal == FitnessGoal.MUSCLE;
    }

    Fit product(Meal meal, int index, Ingredient substitute) {
        var ingredients = new ArrayList<>(meal.ingredients());
        Fit best = null;
        Fit suitable = null;
        for (int grams = 1; grams <= MealPersonalizationService.portionCap(substitute); grams++) {
            ingredients.set(index, portion(substitute, grams));
            Fit fit = evaluate(withIngredients(meal, ingredients));
            if (best == null || fit.score() < best.score()) best = fit;
            if (acceptable(fit, false) && (suitable == null || fit.score() < suitable.score())) suitable = fit;
        }
        if (best == null) return null;

        // Adjust other ingredients only within 15% and only if that improves the match.
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < ingredients.size(); i++) {
                ingredients = new ArrayList<>(best.meal().ingredients());
                Ingredient base = i == index ? substitute : meal.ingredients().get(i);
                int center = (int) Math.round(ingredients.get(i).grams());
                int low = i == index ? Math.max(1, center - 12) : Math.max(1, (int) Math.ceil(base.grams() * .85));
                int high = (int) Math.min(MealPersonalizationService.portionCap(base),
                        i == index ? center + 12 : Math.floor(base.grams() * 1.15));
                for (int grams = low; grams <= high; grams++) {
                    ingredients.set(i, portion(base, grams));
                    var assessed = evaluate(withIngredients(meal, ingredients));
                    double adjustment = 0;
                    for (int j = 0; j < ingredients.size(); j++) {
                        if (j != index) adjustment += distance(ingredients.get(j).grams(), meal.ingredients().get(j).grams(), 4, .15);
                    }
                    var fit = new Fit(assessed.meal(), assessed.score() + .15 * adjustment);
                    if (fit.score() < best.score()) best = fit;
                    if (acceptable(fit, false) && (suitable == null || fit.score() + .1 < suitable.score())) suitable = fit;
                }
            }
        }
        return suitable;
    }

    Fit whole(Meal recipe) {
        Fit best = null;
        double cap = recipe.ingredients().stream()
                .mapToDouble(i -> MealPersonalizationService.portionCap(i) / i.grams()).min().orElse(0);
        for (int step = 45; step <= 200 && step / 100.0 <= cap + .01; step++) {
            double factor = step / 100.0;
            var grams = recipe.ingredients().stream().map(i -> portion(i, Math.max(1, Math.round(i.grams() * factor)))).toList();
            if (grams.stream().anyMatch(i -> i.grams() > MealPersonalizationService.portionCap(i))) continue;
            var fit = evaluate(withIngredients(recipe, grams));
            if (acceptable(fit, true) && (best == null || fit.score() < best.score())) best = fit;
        }
        return best;
    }

    private Fit evaluate(Meal meal) {
        var result = Values.of(meal);
        var daily = restOfDay.plus(result);
        double score = 2 * distance(result.calories, before.calories, 20, .05)
                + (muscle ? 1.8 : 1) * distance(result.protein, before.protein, 4, .15)
                + (lowCarb ? 2 : .8) * distance(result.carbs, before.carbs, 5, .2)
                + .8 * distance(result.fat, before.fat, 3, .2)
                + distance(daily.calories, target.calories, 50, .05)
                + (muscle ? 1 : .4) * distance(daily.protein, target.protein, 8, .1)
                + (lowCarb ? 1.5 : .4) * distance(daily.carbs, target.carbs, 8, .1)
                + .4 * distance(daily.fat, target.fat, 6, .1);
        double massLimit = switch (kind(meal.label())) {
            case "snack" -> 450;
            case "breakfast" -> 650;
            default -> 1000;
        };
        if (meal.ingredients().stream().mapToDouble(Ingredient::grams).sum() > massLimit) score = Double.POSITIVE_INFINITY;
        return new Fit(meal, score);
    }

    private boolean acceptable(Fit fit, boolean whole) {
        if (fit == null || !Double.isFinite(fit.score())) return false;
        var after = Values.of(fit.meal());
        return distance(after.calories, before.calories, 30, whole ? .18 : .13) <= 1
                && distance(after.protein, before.protein, whole ? 8 : 6, muscle ? .22 : .35) <= 1
                && distance(after.fat, before.fat, whole ? 8 : 5, .38) <= 1
                && distance(after.carbs, before.carbs, whole ? 12 : 8, .35) <= 1
                && (!lowCarb || restOfDay.carbs + after.carbs <= Math.max(target.carbs, restOfDay.carbs + before.carbs) + 4);
    }

    private static double distance(double actual, double target, double absolute, double relative) {
        return Math.abs(actual - target) / Math.max(absolute, target * relative);
    }

    static Ingredient portion(Ingredient item, double grams) {
        return new Ingredient(item.name(), grams, item.state(), item.proteinPer100(), item.fatPer100(), item.carbsPer100(), item.foodCode());
    }

    static Meal withIngredients(Meal meal, List<Ingredient> ingredients) {
        return new Meal(meal.label(), meal.name(), List.copyOf(ingredients), meal.preparation(), meal.substitution(), meal.recipeCode());
    }

    static String kind(String label) {
        String value = label.toLowerCase(Locale.ROOT);
        if (value.contains("междин") || value.contains("следобед") || value.contains("snack")) return "snack";
        if (value.contains("закуска") || value.contains("breakfast")) return "breakfast";
        if (value.contains("обяд") || value.contains("lunch")) return "lunch";
        if (value.contains("вечеря") || value.contains("dinner")) return "dinner";
        return value;
    }
}

