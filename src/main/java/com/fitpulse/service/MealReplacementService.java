package com.fitpulse.service;

import com.fitpulse.config.UiText;
import com.fitpulse.model.dto.WeeklyMenu;
import com.fitpulse.model.dto.WeeklyMenu.Ingredient;
import com.fitpulse.model.dto.WeeklyMenu.Meal;
import com.fitpulse.model.entity.Food;
import com.fitpulse.model.entity.MealPlanTemplate;
import com.fitpulse.model.entity.UserMealPlan;
import com.fitpulse.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class MealReplacementService {
    public enum Scope { DAY, PLAN }
    public record Target(LocalDate date, Integer day, int meal, Integer item) {}
    public record Option(String code, String token, Meal meal, MealReplacementFit.Values after,
                         MealReplacementFit.Values dayAfter, double score, Recurring recurring, boolean canSavePlan) {}
    public record Recurring(Meal meal, MealReplacementFit.Values before, MealReplacementFit.Values after,
                            MealReplacementFit.Values dayBefore, MealReplacementFit.Values dayAfter) {}
    public record Preview(LocalDate date, Meal original, Ingredient ingredient, MealReplacementFit.Values before,
                          MealReplacementFit.Values dayBefore, MealReplacementFit.Values target,
                          List<Option> options, Option restore, boolean eaten, boolean past) {}

    private record Context(UserMealPlan plan, LocalDate date, int day, WeeklyMenu weekly, WeeklyMenu.Day effective,
                           Meal meal, Ingredient ingredient, WeeklyMenu.Day originalDay, MealReplacementFit.Values target,
                           Map<String, Food> foods, boolean vegetarian, boolean vegan, boolean lowCarb, boolean eaten,
                           boolean past) {}

    private static final Pattern ENERGY_TARGET = Pattern.compile("изчислена дневна цел: (\\d+) ккал");
    private static final Set<String> PLANT_CATEGORIES = Set.of("Бобови", "Бобови и соя", "Зеленчуци",
            "Зърнени и нишестени", "Плодове", "Мазнини", "Подправки", "Ядки и семена");

    private final PersonalNutritionService nutrition;
    private final MealPlanHistory history;
    private final UserService users;
    private final UserRepository accounts;
    private final UserMealPlanRepository plans;
    private final DailyMealIntakeRepository intake;
    private final FoodRepository foods;
    private final MealPlanTemplateRepository templates;
    private final WeeklyMenuReader menus;
    private final UiText text;

    public MealReplacementService(PersonalNutritionService nutrition, MealPlanHistory history, UserService users,
                                  UserRepository accounts, UserMealPlanRepository plans, DailyMealIntakeRepository intake,
                                  FoodRepository foods, MealPlanTemplateRepository templates, WeeklyMenuReader menus, UiText text) {
        this.nutrition = nutrition;
        this.history = history;
        this.users = users;
        this.accounts = accounts;
        this.plans = plans;
        this.intake = intake;
        this.foods = foods;
        this.templates = templates;
        this.menus = menus;
        this.text = text;
    }

    public Preview preview(long id, Target target, String query) {
        var user = users.getCurrentUser();
        var plan = plans.findByIdAndUser(id, user).filter(UserMealPlan::isListed).orElseThrow(MealReplacementService::missing);
        var context = context(plan, target);
        String needle = Objects.toString(query, "").strip().toLowerCase(Locale.ROOT);
        List<Option> options = context.eaten() ? List.of() : candidates(context, target, needle, null);
        return new Preview(context.date(), context.meal(), context.ingredient(), MealReplacementFit.Values.of(context.meal()),
                MealReplacementFit.Values.of(context.effective()), context.target(), options,
                context.eaten() ? null : restore(context, target), context.eaten(), context.past());
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void confirm(long id, Target target, String code, String token, Scope scope) {
        var user = accounts.lockForLibrary(users.getCurrentUser().getId()).orElseThrow(MealReplacementService::missing);
        var plan = plans.findOwnedForUpdate(id, user).filter(UserMealPlan::isListed).orElseThrow(MealReplacementService::missing);
        var context = context(plan, target);
        if (context.eaten()) throw conflict();
        Option selected = "original".equals(code) ? restore(context, target) :
                candidates(context, target, "", code).stream().findFirst().orElse(null);
        if (selected == null || !selected.token().equals(token)) throw conflict();

        plan.rememberOriginalMenu(history.originalMenu(plan));
        if (scope == Scope.DAY) {
            Meal base = context.weekly().days().get(context.day()).meals().get(target.meal());
            history.saveOverride(plan, context.date(), target.meal(), base.equals(selected.meal()) ? null : selected.meal());
            return;
        }
        if (!selected.canSavePlan()) throw conflict();
        Meal recurring = selected.recurring() == null ? selected.meal() : selected.recurring().meal();
        history.beforeChange(plan);
        var days = new ArrayList<>(context.weekly().days());
        days.set(context.day(), withMeal(days.get(context.day()), target.meal(), recurring));
        var changed = new WeeklyMenu(context.weekly().author(), context.weekly().methodology(), List.copyOf(days));
        plan.setWeeklyMenu(nutrition.json(changed));
        plan.setMeals(nutrition.menuText(plan.getWeeklyMenu()));
        history.saveOverride(plan, context.date(), target.meal(), recurring.equals(selected.meal()) ? null : selected.meal());
    }

    private Context context(UserMealPlan plan, Target target) {
        if (!isActive(plan)) throw missing();
        LocalDate today = MealPlanHistory.today();
        int weekday = target.day() == null ? today.getDayOfWeek().getValue() - 1 : target.day();
        if (weekday < 0 || weekday > 6) throw missing();
        LocalDate date = target.date() == null
                ? today.plusDays(Math.floorMod(weekday - (today.getDayOfWeek().getValue() - 1), 7)) : target.date();
        if (date.isBefore(plan.getCreatedAt().toLocalDate()) || date.isAfter(today.plusDays(6))) throw missing();
        boolean past = date.isBefore(today);
        weekday = date.getDayOfWeek().getValue() - 1;
        var json = history.menuOn(plan, date);
        if (json == null || json.isBlank()) throw missing();
        var weekly = nutrition.parse(json);
        if (weekday >= weekly.days().size()) throw missing();
        var effective = history.effectiveDay(plan, date, weekly.days().get(weekday));
        if (target.meal() < 0 || target.meal() >= effective.meals().size()) throw missing();
        var meal = effective.meals().get(target.meal());
        var item = target.item();
        if (item != null && (item < 0 || item >= meal.ingredients().size())) throw missing();
        var original = nutrition.parse(history.originalMenu(plan));
        var originalDay = weekday < original.days().size() ? original.days().get(weekday) : weekly.days().get(weekday);
        var goal = MealReplacementFit.Values.of(originalDay);
        var energy = ENERGY_TARGET.matcher(Objects.toString(original.methodology(), ""));
        if (energy.find()) {
            goal = new MealReplacementFit.Values(Double.parseDouble(energy.group(1)), goal.protein(), goal.carbs(), goal.fat());
        }
        String style = plan.getDietStyle();
        if (style == null) style = plan.getSourceTemplate() == null
                ? styleFromName(plan.getName()) : dietStyle(plan.getSourceTemplate());
        boolean vegan = style.equals("vegan");
        boolean vegetarian = vegan || style.equals("vegetarian");
        boolean lowCarb = style.equals("low-carb");
        boolean eaten = intake.findAllByUserAndPlanIdAndIntakeDate(plan.getUser(), plan.getId(), date).stream()
                .anyMatch(entry -> entry.getMealIndex() == target.meal());
        return new Context(plan, date, weekday, weekly, effective, meal, item == null ? null : meal.ingredients().get(item),
                originalDay, goal, foods.findAll().stream().collect(Collectors.toMap(Food::getCode, Function.identity())),
                vegetarian, vegan, lowCarb, eaten, past);
    }

    public boolean isActive(UserMealPlan plan) {
        var active = DailyMealIntakeService.activePlan(plans.findAllByUserOrderByCreatedAtDesc(plan.getUser()).stream()
                .filter(UserMealPlan::isListed).toList());
        return active != null && active.getId().equals(plan.getId());
    }

    static String dietStyle(MealPlanTemplate template) {
        return styleFromName(Objects.toString(template.getDemoCode(), "") + " " + template.getName());
    }

    private static String styleFromName(String name) {
        String value = name.toLowerCase(Locale.ROOT);
        if (value.contains("веган") || value.contains("vegan")) return "vegan";
        if (value.contains("вегетари") || value.contains("vegetarian")) return "vegetarian";
        if (value.contains("low-carb") || value.contains("нисковъглехидрат")) return "low-carb";
        return "standard";
    }

    private List<Option> candidates(Context context, Target target, String query, String selectedCode) {
        var fit = new MealReplacementFit(context.meal(), context.effective(), context.target(), context.plan().getGoal(), context.lowCarb());
        List<Option> options = new ArrayList<>();
        if (target.item() != null) {
            Food original = context.foods().get(context.ingredient().foodCode());
            if (original == null) return List.of();
            for (Food food : context.foods().values()) {
                if ((selectedCode != null && !selectedCode.equals(food.getCode())) || food.getCode().equals(original.getCode())
                        || !matches(food.getName(), query) || !compatible(original, food) || !allowed(context, food)) continue;
                var replacement = fit.product(context.meal(), target.item(), ingredient(food, 1));
                if (replacement != null && compliantMeal(context, replacement.meal())) {
                    options.add(option(context, target, food.getCode(), renamed(replacement.meal()),
                            replacement.score(), null));
                }
            }
        } else {
            for (var entry : recipes().entrySet()) {
                var meal = entry.getValue();
                if ((selectedCode != null && !selectedCode.equals(entry.getKey()))
                        || !MealReplacementFit.kind(meal.label()).equals(MealReplacementFit.kind(context.meal().label()))
                        || meal.name().equals(context.meal().name()) || !matches(meal.name(), query)
                        || !compliantMeal(context, meal)) continue;
                var ingredients = meal.ingredients().stream()
                        .map(i -> ingredient(context.foods().get(i.foodCode()), i.grams())).toList();
                var recipe = new Meal(context.meal().label(), meal.name(), ingredients, meal.preparation(), meal.substitution(), meal.recipeCode());
                var replacement = fit.whole(recipe);
                if (replacement != null) options.add(option(context, target, entry.getKey(),
                        replacement.meal(), replacement.score(), recipe));
            }
        }
        return options.stream().sorted(Comparator.comparingDouble(Option::score).thenComparing(Option::code)).limit(24).toList();
    }

    private Map<String, Meal> recipes() {
        var recipes = new LinkedHashMap<String, Meal>();
        var represented = new HashSet<String>();
        RecipeAssets.all().forEach(r -> {
            recipes.put(r.code(), r.meal());
            represented.add(recipeIdentity(r.meal()));
        });
        for (var template : templates.findAllByActiveTrueOrderByName()) {
            var menu = menus.read(template);
            for (var day : menu.days()) {
                for (var meal : day.meals()) {
                    if (represented.add(recipeIdentity(meal))) recipes.put("catalog-" + digest(meal.toString()), meal);
                }
            }
        }
        return recipes;
    }

    private static String recipeIdentity(Meal meal) {
        return MealReplacementFit.kind(meal.label()) + "|" + meal.name() + "|"
                + meal.ingredients().stream().map(Ingredient::foodCode).toList();
    }

    private Option restore(Context context, Target target) {
        if (target.meal() >= context.originalDay().meals().size()) return null;
        Meal original = context.originalDay().meals().get(target.meal());
        if (target.item() != null) {
            int index = target.item();
            if (!original.name().equals(context.meal().name().replaceFirst("^Личен вариант на ", ""))
                    || index >= original.ingredients().size() || original.ingredients().get(index).equals(context.ingredient())) return null;
            var ingredients = new ArrayList<>(context.meal().ingredients());
            ingredients.set(index, original.ingredients().get(index));
            original = ingredients.equals(original.ingredients()) ? original : MealReplacementFit.withIngredients(context.meal(), ingredients);
        }
        if (original.equals(context.meal())) return null;
        return option(context, target, "original", original, 0, null);
    }

    private static Option option(Context context, Target target, String code, Meal meal, double score, Meal recipe) {
        var baseDay = context.weekly().days().get(context.day());
        boolean separate = !baseDay.equals(context.effective());
        var recurring = separate && !context.past() ? recurring(context, target, baseDay, code, recipe) : null;
        var token = digest(context.plan().getId() + "|" + context.date() + "|" + target.meal() + "|" + target.item()
                + "|" + context.effective() + "|" + baseDay + "|" + code + "|" + meal + "|" + recurring);
        return new Option(code, token, meal, MealReplacementFit.Values.of(meal),
                MealReplacementFit.Values.of(withMeal(context.effective(), target.meal(), meal)), score,
                recurring, !context.past() && (!separate || recurring != null));
    }

    private static Recurring recurring(Context context, Target target, WeeklyMenu.Day baseDay, String code, Meal recipe) {
        var base = baseDay.meals().get(target.meal());
        var fitter = new MealReplacementFit(base, baseDay, context.target(), context.plan().getGoal(), context.lowCarb());
        Meal replacement;
        if (target.item() == null) {
            if ("original".equals(code)) replacement = context.originalDay().meals().get(target.meal());
            else {
                var fit = fitter.whole(recipe);
                if (fit == null) return null;
                replacement = fit.meal();
            }
        } else {
            int index = target.item();
            if (index >= base.ingredients().size() || !recipeName(base).equals(recipeName(context.meal()))) return null;
            if ("original".equals(code)) {
                var original = context.originalDay().meals().get(target.meal());
                var adjusted = new ArrayList<>(base.ingredients());
                adjusted.set(index, original.ingredients().get(index));
                replacement = adjusted.equals(original.ingredients()) ? original : MealReplacementFit.withIngredients(base, adjusted);
            } else {
                var previous = context.foods().get(base.ingredients().get(index).foodCode());
                var substitute = context.foods().get(code);
                if (previous == null || !compatible(previous, substitute)) return null;
                var fit = fitter.product(base, index, ingredient(substitute, 1));
                if (fit == null || !compliantMeal(context, fit.meal())) return null;
                replacement = renamed(fit.meal());
            }
        }
        return new Recurring(replacement, MealReplacementFit.Values.of(base), MealReplacementFit.Values.of(replacement),
                MealReplacementFit.Values.of(baseDay), MealReplacementFit.Values.of(withMeal(baseDay, target.meal(), replacement)));
    }

    private static Meal renamed(Meal meal) {
        return new Meal(meal.label(), "Личен вариант на " + recipeName(meal), meal.ingredients(),
                meal.preparation(), meal.substitution(), meal.recipeCode());
    }

    private static String recipeName(Meal meal) {
        return meal.name().replaceFirst("^Личен вариант на ", "");
    }

    private static WeeklyMenu.Day withMeal(WeeklyMenu.Day day, int index, Meal meal) {
        var meals = new ArrayList<>(day.meals());
        meals.set(index, meal);
        return new WeeklyMenu.Day(day.title(), List.copyOf(meals));
    }

    private boolean matches(String name, String query) {
        return query.isEmpty() || name.toLowerCase(Locale.ROOT).contains(query)
                || text.catalog(name).toLowerCase(Locale.ROOT).contains(query);
    }

    static boolean compatible(Food original, Food candidate) {
        String a = original.getCategory(), b = candidate.getCategory();
        if (a.equals(b)) return !a.equals("Други");
        if (a.startsWith("Бобови") && b.startsWith("Бобови")) return true;
        if (a.equals("Месо и риба") || a.equals("Яйца") || a.startsWith("Бобови")) {
            return (b.equals("Месо и риба") || b.equals("Яйца") || b.startsWith("Бобови"))
                    && candidate.getProtein().doubleValue() >= 8;
        }
        return false;
    }

    private static boolean allowed(Context context, Food food) {
        if (food == null || !valid(food.getProtein()) || !valid(food.getCarbs()) || !valid(food.getFat())) return false;
        if (!context.vegetarian()) return true;
        String name = food.getName().toLowerCase(Locale.ROOT);
        if (food.getCategory().equals("Месо и риба") || name.contains("желатин") || name.contains("бульон")
                || name.contains("риба") || name.contains("сланина") || name.contains("масло гхи") || name.contains("свинска мас")) return false;
        if (context.vegan()) {
            return PLANT_CATEGORIES.contains(food.getCategory()) && !name.contains("пчелен") && !name.contains("мед")
                    && !name.contains("краве") && !name.contains("сметана") && !name.contains("яйч")
                    && !name.contains("паста") && !name.contains("хляб") && !name.contains("тортила")
                    && !name.contains("питка") && !name.contains("сухар");
        }
        return PLANT_CATEGORIES.contains(food.getCategory()) || Set.of("Яйца", "Млечни продукти").contains(food.getCategory());
    }

    private static boolean compliantMeal(Context context, Meal meal) {
        return !meal.ingredients().isEmpty() && meal.ingredients().stream().allMatch(i ->
                Double.isFinite(i.grams()) && i.grams() > 0 && allowed(context, context.foods().get(i.foodCode())));
    }

    private static boolean valid(java.math.BigDecimal value) {
        return value != null && value.signum() >= 0 && value.doubleValue() <= 100;
    }

    private static Ingredient ingredient(Food food, double grams) {
        return new Ingredient(food.getName(), grams, food.getState(), food.getProtein().doubleValue(),
                food.getFat().doubleValue(), food.getCarbs().doubleValue(), food.getCode());
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }
    private static ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT); }
}

