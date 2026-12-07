package com.fitpulse.service;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.fitpulse.exception.FitPulseException;
import com.fitpulse.model.dto.WeeklyMenu;
import com.fitpulse.model.entity.*;
import com.fitpulse.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Service @Transactional(readOnly=true)
public class PersonalNutritionService {
    private final UserMealPlanRepository plans;private final FoodRepository foods;private final ShoppingCheckRepository checks;private final UserService users;private final ObjectMapper mapper;

    @org.springframework.beans.factory.annotation.Autowired private MealPlanHistory intakeHistory;
    public PersonalNutritionService(UserMealPlanRepository plans,FoodRepository foods,ShoppingCheckRepository checks,UserService users,ObjectMapper mapper){this.plans=plans;this.foods=foods;this.checks=checks;this.users=users;this.mapper=mapper;}
    public UserMealPlan owned(Long id){return plans.findByIdAndUser(id,users.getCurrentUser()).filter(UserMealPlan::isListed).orElseThrow(()->new FitPulseException("Личният режим не е намерен."));}
    private UserMealPlan locked(Long id){return plans.findOwnedForUpdate(id,users.getCurrentUser()).filter(UserMealPlan::isListed).orElseThrow(()->new FitPulseException("Личният режим не е намерен."));}
    @Transactional public void rename(Long id,String name){if(name==null||name.isBlank()||name.strip().length()>150)throw new FitPulseException("Въведи име до 150 знака.");locked(id).setName(name.strip());}
    public WeeklyMenu menu(UserMealPlan plan){if(plan.getWeeklyMenu()==null||plan.getWeeklyMenu().isBlank())throw new FitPulseException("Това е запазено текстово копие. За интерактивни грамажи добави ново копие от библиотеката.");return parse(plan.getWeeklyMenu());}
    public WeeklyMenu parse(String json){try{return mapper.readValue(json,WeeklyMenu.class);}catch(Exception e){throw new FitPulseException("Съдържанието на режима не може да се прочете.");}}
    public WeeklyMenu upcomingMenu(UserMealPlan plan, WeeklyMenu weekly) {
        var today = MealPlanHistory.today();
        var days = new ArrayList<WeeklyMenu.Day>();
        for (int i = 0; i < weekly.days().size(); i++) {
            var date = today.plusDays(Math.floorMod(i + 1 - today.getDayOfWeek().getValue(), 7));
            days.add(intakeHistory.effectiveDay(plan, date, weekly.days().get(i)));
        }
        return new WeeklyMenu(weekly.author(), weekly.methodology(), List.copyOf(days));
    }
    public String canonicalJson(String json){
        WeeklyMenu menu=parse(RecipeInstructions.repair(json,mapper));List<Food> catalog=foods.findAll();List<WeeklyMenu.Day> days=new ArrayList<>();
        for(var day:menu.days()){
            List<WeeklyMenu.Meal> meals=new ArrayList<>();
            for(var meal:day.meals()){
                List<WeeklyMenu.Ingredient> ingredients=new ArrayList<>();
                for(var ingredient:meal.ingredients()){
                    Food food=catalog.stream().filter(f->f.getCode().equals(ingredient.foodCode())||(f.getName().equals(ingredient.name())&&f.getState().equals(ingredient.state()))).findFirst().orElseThrow(()->new FitPulseException("Продуктът липсва в хранителната база: "+ingredient.name()));
                    ingredients.add(ingredient(food,BigDecimal.valueOf(ingredient.grams())));
                }
                meals.add(new WeeklyMenu.Meal(meal.label(),meal.name(),ingredients,meal.preparation(),meal.substitution(),meal.recipeCode()));
            }
            days.add(new WeeklyMenu.Day(day.title(),meals));
        }
        return json(new WeeklyMenu(menu.author(),menu.methodology(),days));
    }
    String json(WeeklyMenu menu){try{return mapper.writeValueAsString(menu);}catch(Exception e){throw new IllegalStateException(e);}}
    public long originalCalories(String source){var menu=parse(canonicalJson(source));return Math.round(menu.days().stream().mapToDouble(d->4*d.protein()+9*d.fat()+4*d.carbs()).average().orElseThrow(()->new FitPulseException("Липсват дни в режима.")));}
    public String menuText(String source){return plainText(parse(source));}
    private WeeklyMenu.Ingredient ingredient(Food food,BigDecimal grams){return new WeeklyMenu.Ingredient(food.getName(),grams.doubleValue(),food.getState(),food.getProtein().doubleValue(),food.getFat().doubleValue(),food.getCarbs().doubleValue(),food.getCode());}
    public WeeklyMenu.Ingredient selected(WeeklyMenu menu,int day,int meal,int item){
        if(day<0||day>=menu.days().size()||meal<0||meal>=menu.days().get(day).meals().size()||item<0||item>=menu.days().get(day).meals().get(meal).ingredients().size())throw new FitPulseException("Съставката не е намерена.");return menu.days().get(day).meals().get(meal).ingredients().get(item);
    }
    public WeeklyMenu.Meal mealAt(Long id, int day, int meal) {
        var plan = owned(id);
        var menu = upcomingMenu(plan, menu(plan));
        selected(menu, day, meal, 0);
        return menu.days().get(day).meals().get(meal);
    }
        private void quantity(BigDecimal grams){if(grams==null||grams.compareTo(new BigDecimal("1"))<0||grams.compareTo(new BigDecimal("2000"))>0||grams.stripTrailingZeros().scale()>2)throw new FitPulseException("Въведи количество от 1 до 2000 г с най-много два десетични знака.");}
    @Transactional
    public void changeGrams(Long id, int day, int meal, int item, BigDecimal grams) {
        quantity(grams);
        var plan = locked(id);
        var menu = menu(plan);
        var original = selected(menu, day, meal, item);
        var days = new ArrayList<>(menu.days());
        var previousDay = days.get(day);
        var meals = new ArrayList<>(previousDay.meals());
        var previousMeal = meals.get(meal);
        var ingredients = new ArrayList<>(previousMeal.ingredients());
        ingredients.set(item, MealReplacementFit.portion(original, grams.doubleValue()));
        meals.set(meal, MealReplacementFit.withIngredients(previousMeal, ingredients));
        days.set(day, new WeeklyMenu.Day(previousDay.title(), meals));
        var changed = new WeeklyMenu(menu.author(), menu.methodology(), days);
        if (intakeHistory != null) {
            plan.rememberOriginalMenu(intakeHistory.originalMenu(plan));
            intakeHistory.beforeChange(plan);
        }
        plan.setWeeklyMenu(json(changed));
        plan.setMeals(plainText(changed));
    }
    public record ShoppingItem(String code,String name,String state,String category,BigDecimal grams,boolean checked){}
    @Transactional public List<Integer> resetShopping(Long id,List<Integer> requested,java.time.LocalDate from){
        var plan=locked(id);var selected=shopping(id,requested,from).days();
        checks.findAllByPlanOrderByIdDesc(plan).forEach(check->check.setChecked(false));return selected;
    }
    public Map<String,Long> totals(WeeklyMenu.Meal meal){return Map.of("calories",meal.getCalories(),"protein",meal.getProtein(),"fat",meal.getFat(),"carbs",meal.getCarbs());}
    public Map<String,Long> totals(WeeklyMenu.Day day){return Map.of("calories",day.getCalories(),"protein",day.getProtein(),"fat",day.getFat(),"carbs",day.getCarbs());}
    public Map<String,Object> savedTotals(Long id,int day,int meal,BigDecimal grams){var menu=menu(owned(id));return Map.of("saved",true,"grams",grams,"meal",totals(menu.days().get(day).meals().get(meal)),"day",totals(menu.days().get(day)));}
    public record ShoppingList(String scope, java.time.LocalDate from, List<Integer> days,
                               Map<Integer, java.time.LocalDate> dates, List<ShoppingItem> items) {}
    private record ShoppingProduct(String code, String state) {}

    public ShoppingList shopping(Long id, List<Integer> requested, java.time.LocalDate requestedFrom) {
        var plan = owned(id);
        var base = menu(plan);
        var from = requestedFrom == null ? MealPlanHistory.today() : requestedFrom;
        var days = requested == null ? List.<Integer>of() : requested.stream().distinct().sorted().toList();
        if (days.stream().anyMatch(d -> d < 1 || d > base.days().size())) {
            throw new FitPulseException("Избери валидни дни.");
        }
        var dates = new LinkedHashMap<Integer, java.time.LocalDate>();
        for (int i = 1; i <= Math.min(7, base.days().size()); i++) {
            dates.put(i, from.plusDays(Math.floorMod(i - from.getDayOfWeek().getValue(), 7)));
        }
        var totals = new LinkedHashMap<ShoppingProduct, BigDecimal>();
        var ingredients = new HashMap<ShoppingProduct, WeeklyMenu.Ingredient>();
        for (int day : days) {
            var date = dates.get(day);
            if (date.isBefore(plan.getCreatedAt().toLocalDate())) continue;
            var json = intakeHistory.menuOn(plan, date);
            if (json == null) continue;
            var weekly = date.isBefore(MealPlanHistory.today()) ? parse(json) : base;
            if (day > weekly.days().size()) continue;
            var effective = intakeHistory.effectiveDay(plan, date, weekly.days().get(day - 1));
            for (var meal : effective.meals()) {
                for (var item : meal.ingredients()) {
                    var key = new ShoppingProduct(Objects.toString(item.foodCode(), item.name()), item.state());
                    totals.merge(key, BigDecimal.valueOf(item.grams()), BigDecimal::add);
                    ingredients.put(key, item);
                }
            }
        }
        String scope = digest(from + "|" + days + "|" + totals);
        var purchased = new HashMap<String, ShoppingCheck>();
        checks.findAllByPlanAndScope(plan, digest(days.toString())).forEach(c -> purchased.put(c.getFoodCode(), c));
        checks.findAllByPlanOrderByIdDesc(plan).forEach(c -> purchased.putIfAbsent(c.getFoodCode(), c));
        checks.findAllByPlanAndScope(plan, digest("product-check-v11")).forEach(c -> purchased.put(c.getFoodCode(), c));

        var catalog = foods.findAll().stream().collect(java.util.stream.Collectors.toMap(Food::getCode, java.util.function.Function.identity()));
        var result = new ArrayList<ShoppingItem>();
        totals.forEach((key, amount) -> {
            var item = ingredients.get(key);
            var food = catalog.get(key.code());
            String code = food != null && Objects.equals(food.getState(), key.state()) ? key.code()
                    : "state-" + digest(key.code() + "|" + key.state());
            var check = purchased.get(code);
            result.add(new ShoppingItem(code, item.name(), item.state(), food == null ? "Други" : food.getCategory(),
                    amount.stripTrailingZeros().scale() < 0 ? amount.setScale(0) : amount.stripTrailingZeros(),
                    check != null && check.isChecked()));
        });
        result.sort(Comparator.comparing(ShoppingItem::category).thenComparing(ShoppingItem::name).thenComparing(ShoppingItem::state));
        return new ShoppingList(scope, from, days, dates, result);
    }

    @Transactional
    public void check(Long id, List<Integer> days, java.time.LocalDate from, String scope, String code, boolean checked) {
        var plan = locked(id);
        var shopping = shopping(id, days, from);
        if (!shopping.scope().equals(scope)) throw new FitPulseException("Списъкът е променен. Презареди го преди отбелязване.");
        var item = shopping.items().stream().filter(i -> i.code().equals(code)).findFirst()
                .orElseThrow(() -> new FitPulseException("Продуктът не е в списъка."));
        String selection = digest("product-check-v11");
        var check = checks.findByPlanAndScopeAndFoodCode(plan, selection, code).orElseGet(ShoppingCheck::new);
        check.setPlan(plan);
        check.setScope(selection);
        check.setFoodCode(code);
        check.setGrams(item.grams());
        check.setChecked(checked);
        checks.save(check);
    }
    private String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private String plainText(WeeklyMenu menu){StringBuilder text=new StringBuilder("Лично интерактивно меню\n");for(var day:menu.days()){text.append("\n").append(day.title()).append(" — ").append(day.getCalories()).append(" ккал; Б ").append(day.getProtein()).append(" г / М ").append(day.getFat()).append(" г / В ").append(day.getCarbs()).append(" г\n");for(var meal:day.meals()){text.append(meal.label()).append(": ").append(meal.name()).append("\n");for(var i:meal.ingredients())text.append(i.name()).append(" — ").append(i.getQuantity()).append(" (").append(i.state()).append(")\n");text.append(meal.preparation()).append("\n");}}return text.toString();}
}
