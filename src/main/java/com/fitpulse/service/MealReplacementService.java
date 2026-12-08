package com.fitpulse.service;

import com.fitpulse.config.UiText;
import com.fitpulse.model.dto.WeeklyMenu;
import com.fitpulse.model.dto.WeeklyMenu.Ingredient;
import com.fitpulse.model.dto.WeeklyMenu.Meal;
import com.fitpulse.model.entity.ExcludedFood;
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
                           Map<String, Food> foods, boolean vegetarian, boolean vegan, boolean lowCarb,
                           Set<String> excluded, boolean eaten,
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
    private final ExcludedFoodRepository excludedFoods;

    public MealReplacementService(PersonalNutritionService nutrition, MealPlanHistory history, UserService users,
                                  UserRepository accounts, UserMealPlanRepository plans, DailyMealIntakeRepository intake,
                                  FoodRepository foods, MealPlanTemplateRepository templates, WeeklyMenuReader menus, UiText text,
                                  ExcludedFoodRepository excludedFoods) {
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
        this.excludedFoods = excludedFoods;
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
        var originalDay = originalDay(original, weekly, weekday);
        var diet = diet(plan);
        boolean eaten = intake.findAllByUserAndPlanIdAndIntakeDate(plan.getUser(), plan.getId(), date).stream()
                .anyMatch(entry -> entry.getMealIndex() == target.meal());
        return new Context(plan, date, weekday, weekly, effective, meal, item == null ? null : meal.ingredients().get(item),
                originalDay, goal(original, originalDay), foodsByCode(),
                diet.vegetarian(), diet.vegan(), diet.lowCarb(), excludedCodes(plan.getUser()), eaten, past);
    }

    private record Diet(boolean vegetarian, boolean vegan, boolean lowCarb) {}

    private static Diet diet(UserMealPlan plan) {
        String style = plan.getDietStyle();
        if (style == null) style = plan.getSourceTemplate() == null
                ? styleFromName(plan.getName()) : dietStyle(plan.getSourceTemplate());
        boolean vegan = style.equals("vegan");
        return new Diet(vegan || style.equals("vegetarian"), vegan, style.equals("low-carb"));
    }

    private static WeeklyMenu.Day originalDay(WeeklyMenu original, WeeklyMenu weekly, int weekday) {
        return weekday < original.days().size() ? original.days().get(weekday) : weekly.days().get(weekday);
    }

    /** The day's target: macros of the original day, energy from the personalised calculation when present. */
    private static MealReplacementFit.Values goal(WeeklyMenu original, WeeklyMenu.Day originalDay) {
        var goal = MealReplacementFit.Values.of(originalDay);
        var energy = ENERGY_TARGET.matcher(Objects.toString(original.methodology(), ""));
        if (energy.find()) {
            goal = new MealReplacementFit.Values(Double.parseDouble(energy.group(1)), goal.protein(), goal.carbs(), goal.fat());
        }
        return goal;
    }

    private Map<String, Food> foodsByCode() {
        return foods.findAll().stream().collect(Collectors.toMap(Food::getCode, Function.identity()));
    }

    private Set<String> excludedCodes(com.fitpulse.model.entity.User user) {
        return excludedFoods.findAllByUser(user).stream().map(ExcludedFood::getFoodCode).collect(Collectors.toUnmodifiableSet());
    }

    // ---- "Не ям": replace excluded foods in the user's plans ----

    /** How many meals were changed and which could not be changed (day title + meal name). */
    public record ExclusionResult(int changedMeals, List<String> unresolved) {}

    /**
     * Replaces every excluded food in the user's listed plans with a compatible food of similar macros,
     * or, when no single food fits, with a whole recipe without excluded foods. Past days stay unchanged:
     * the previous weekly menu is kept in the plan history before the first change of the day.
     */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public ExclusionResult applyExclusions(com.fitpulse.model.entity.User current) {
        var user = accounts.lockForLibrary(current.getId()).orElseThrow(MealReplacementService::missing);
        var excluded = excludedCodes(user);
        int changed = 0;
        List<String> unresolved = new ArrayList<>();
        if (excluded.isEmpty()) return new ExclusionResult(0, List.of());
        var catalog = foodsByCode();
        for (var listed : plans.findAllByUserOrderByCreatedAtDesc(user)) {
            if (!listed.isListed() || listed.getWeeklyMenu() == null || listed.getWeeklyMenu().isBlank()) continue;
            var plan = plans.findOwnedForUpdate(listed.getId(), user).orElse(null);
            if (plan == null) continue;
            var diet = diet(plan);
            var weekly = nutrition.parse(plan.getWeeklyMenu());
            var original = nutrition.parse(history.originalMenu(plan));
            var days = new ArrayList<>(weekly.days());
            int planChanges = 0;
            for (int d = 0; d < days.size(); d++) {
                var goal = goal(original, originalDay(original, weekly, d));
                for (int m = 0; m < days.get(d).meals().size(); m++) {
                    var meal = days.get(d).meals().get(m);
                    if (!containsAny(meal, excluded)) continue;
                    var replacement = avoid(meal, days.get(d), m, goal, plan, diet, excluded, catalog);
                    if (replacement == null) {
                        unresolved.add(days.get(d).title() + " – " + meal.name());
                    } else {
                        days.set(d, withMeal(days.get(d), m, replacement));
                        planChanges++;
                    }
                }
            }
            if (planChanges > 0) {
                plan.rememberOriginalMenu(history.originalMenu(plan));
                history.beforeChange(plan);
                var adjusted = new WeeklyMenu(weekly.author(), weekly.methodology(), List.copyOf(days));
                plan.setWeeklyMenu(nutrition.json(adjusted));
                plan.setMeals(nutrition.menuText(plan.getWeeklyMenu()));
                weekly = adjusted;
                changed += planChanges;
            }
            // Single-day replacements from today on may still contain an excluded food.
            for (var override : history.overridesFrom(plan, MealPlanHistory.today())) {
                var meal = override.meal();
                if (!containsAny(meal, excluded)) continue;
                int weekday = override.date().getDayOfWeek().getValue() - 1;
                if (weekday >= weekly.days().size()) continue;
                var day = history.effectiveDay(plan, override.date(), weekly.days().get(weekday));
                var goal = goal(original, originalDay(original, weekly, weekday));
                var replacement = avoid(meal, day, override.index(), goal, plan, diet, excluded, catalog);
                if (replacement == null) {
                    unresolved.add(override.date() + " – " + meal.name());
                } else {
                    var base = weekly.days().get(weekday).meals().get(override.index());
                    history.saveOverride(plan, override.date(), override.index(), base.equals(replacement) ? null : replacement);
                    changed++;
                }
            }
        }
        return new ExclusionResult(changed, List.copyOf(unresolved));
    }

    private static boolean containsAny(Meal meal, Set<String> excluded) {
        return meal.ingredients().stream().anyMatch(i -> excluded.contains(i.foodCode()));
    }

    /** The meal without excluded foods: product swaps first, a whole recipe as fallback; null if neither fits. */
    private Meal avoid(Meal meal, WeeklyMenu.Day day, int index, MealReplacementFit.Values goal, UserMealPlan plan,
                       Diet diet, Set<String> excluded, Map<String, Food> catalog) {
        var dayWithMeal = withMeal(day, index, meal);
        var fit = new MealReplacementFit(meal, dayWithMeal, goal, plan.getGoal(), diet.lowCarb());
        Meal current = meal;
        boolean swapped = true;
        for (int i = 0; i < current.ingredients().size() && swapped; i++) {
            var ingredient = current.ingredients().get(i);
            if (!excluded.contains(ingredient.foodCode())) continue;
            Food original = catalog.get(ingredient.foodCode());
            MealReplacementFit.Fit best = null;
            if (original != null) {
                for (Food food : catalog.values()) {
                    if (food.getCode().equals(original.getCode()) || !compatible(original, food)
                            || !allowed(diet, excluded, food)) continue;
                    var candidate = fit.product(current, i, ingredient(food, 1));
                    if (candidate != null && (best == null || candidate.score() < best.score())) best = candidate;
                }
            }
            swapped = best != null;
            if (swapped) current = best.meal();
        }
        if (swapped && current.ingredients().stream().allMatch(i -> allowedCode(diet, excluded, catalog, i.foodCode()))) {
            return renamed(current);
        }
        MealReplacementFit.Fit best = null;
        for (var recipe : recipes().values()) {
            if (!MealReplacementFit.kind(recipe.label()).equals(MealReplacementFit.kind(meal.label()))
                    || recipe.ingredients().isEmpty()
                    || !recipe.ingredients().stream().allMatch(i -> allowedCode(diet, excluded, catalog, i.foodCode()))) continue;
            var ingredients = recipe.ingredients().stream().map(i -> ingredient(catalog.get(i.foodCode()), i.grams())).toList();
            var candidate = fit.whole(new Meal(meal.label(), recipe.name(), ingredients, recipe.preparation(),
                    recipe.substitution(), recipe.recipeCode()));
            if (candidate != null && (best == null || candidate.score() < best.score())) best = candidate;
        }
        return best == null ? null : best.meal();
    }

    private static boolean allowedCode(Diet diet, Set<String> excluded, Map<String, Food> catalog, String code) {
        return allowed(diet, excluded, catalog.get(code));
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
        Map<String, String> names = new HashMap<>();
        if (target.item() != null) {
            Food original = context.foods().get(context.ingredient().foodCode());
            if (original == null) return List.of();
            String current = nameKey(original.getName());
            for (Food food : context.foods().values()) {
                if ((selectedCode != null && !selectedCode.equals(food.getCode())) || food.getCode().equals(original.getCode())
                        || nameKey(food.getName()).equals(current)
                        || !matches(food.getName(), query) || !compatible(original, food) || !allowed(context, food)) continue;
                var replacement = fit.product(context.meal(), target.item(), ingredient(food, 1));
                if (replacement != null && compliantMeal(context, replacement.meal())) {
                    options.add(option(context, target, food.getCode(), renamed(replacement.meal()),
                            replacement.score(), null));
                    names.put(food.getCode(), nameKey(food.getName()));
                }
            }
        } else {
            // The meal on the plate now is never offered back, also after a product swap renamed it "Личен вариант на …".
            String current = nameKey(recipeName(context.meal()));
            for (var entry : recipes().entrySet()) {
                var meal = entry.getValue();
                if ((selectedCode != null && !selectedCode.equals(entry.getKey()))
                        || !MealReplacementFit.kind(meal.label()).equals(MealReplacementFit.kind(context.meal().label()))
                        || nameKey(recipeName(meal)).equals(current) || !matches(meal.name(), query)
                        || !compliantMeal(context, meal) || containsAny(meal, context.excluded())) continue;
                var ingredients = meal.ingredients().stream()
                        .map(i -> ingredient(context.foods().get(i.foodCode()), i.grams())).toList();
                var recipe = new Meal(context.meal().label(), meal.name(), ingredients, meal.preparation(), meal.substitution(), meal.recipeCode());
                var replacement = fit.whole(recipe);
                if (replacement != null) {
                    options.add(option(context, target, entry.getKey(), replacement.meal(), replacement.score(), recipe));
                    names.put(entry.getKey(), nameKey(recipeName(meal)));
                }
            }
        }
        return distinctByName(options, names, MealReplacementFit.Values.of(context.meal()).calories()).stream()
                .sorted(Comparator.comparingDouble(Option::score).thenComparing(Option::code)).limit(24).toList();
    }

    /** Of options with the same name ("Яйце" and "Яйца" included) keeps the one closest in calories to the current meal. */
    static List<Option> distinctByName(List<Option> options, Map<String, String> names, double calories) {
        var best = new LinkedHashMap<String, Option>();
        for (Option option : options) {
            best.merge(names.getOrDefault(option.code(), option.code()), option, (kept, next) -> {
                double a = Math.abs(kept.after().calories() - calories), b = Math.abs(next.after().calories() - calories);
                return b < a || (b == a && next.code().compareTo(kept.code()) < 0) ? next : kept;
            });
        }
        return List.copyOf(best.values());
    }

    /** Compares names by word stems, so case and singular/plural ("яйце", "яйца") do not count as a different option. */
    static String nameKey(String name) {
        return Arrays.stream(Objects.toString(name, "").toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+"))
                .filter(word -> !word.isEmpty())
                .map(word -> word.length() > 3 ? word.replaceFirst("(?:та|те|ът|ят|[аеиоуъяйь])+$", "") : word)
                .collect(Collectors.joining(" "));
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
        // Restoring would bring back a food from the "Не ям" list.
        if (original.equals(context.meal()) || containsAny(original, context.excluded())) return null;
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

    /** A food the user may get as a substitute: fits the plan's diet and is not on the "Не ям" list. */
    private static boolean allowed(Context context, Food food) {
        return allowed(new Diet(context.vegetarian(), context.vegan(), context.lowCarb()), context.excluded(), food);
    }

    private static boolean allowed(Diet diet, Set<String> excluded, Food food) {
        return food != null && !excluded.contains(food.getCode()) && fitsDiet(diet, food);
    }

    private static boolean fitsDiet(Diet diet, Food food) {
        if (food == null || !valid(food.getProtein()) || !valid(food.getCarbs()) || !valid(food.getFat())) return false;
        if (!diet.vegetarian()) return true;
        String name = food.getName().toLowerCase(Locale.ROOT);
        if (food.getCategory().equals("Месо и риба") || name.contains("желатин") || name.contains("бульон")
                || name.contains("риба") || name.contains("сланина") || name.contains("масло гхи") || name.contains("свинска мас")) return false;
        if (diet.vegan()) {
            return PLANT_CATEGORIES.contains(food.getCategory()) && !name.contains("пчелен") && !name.contains("мед")
                    && !name.contains("краве") && !name.contains("сметана") && !name.contains("яйч")
                    && !name.contains("паста") && !name.contains("хляб") && !name.contains("тортила")
                    && !name.contains("питка") && !name.contains("сухар");
        }
        return PLANT_CATEGORIES.contains(food.getCategory()) || Set.of("Яйца", "Млечни продукти").contains(food.getCategory());
    }

    private static boolean compliantMeal(Context context, Meal meal) {
        return !meal.ingredients().isEmpty() && meal.ingredients().stream().allMatch(i ->
                Double.isFinite(i.grams()) && i.grams() > 0
                        && fitsDiet(new Diet(context.vegetarian(), context.vegan(), context.lowCarb()), context.foods().get(i.foodCode())));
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

