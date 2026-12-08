package com.fitpulse.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitpulse.model.dto.WeeklyMenu;
import com.fitpulse.model.entity.DailyMealIntake;
import com.fitpulse.model.entity.OffPlanEntry;
import com.fitpulse.model.entity.User;
import com.fitpulse.model.entity.UserMealPlan;
import com.fitpulse.repository.DailyMealIntakeRepository;
import com.fitpulse.repository.UserMealPlanRepository;
import com.fitpulse.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

@Service
public class DailyMealIntakeService {
    private final UserService users;
    private final UserRepository accounts;
    private final UserMealPlanRepository plans;
    private final DailyMealIntakeRepository intake;
    private final PersonalNutritionService nutrition;
    private final EntityManager entities;
    private final ObjectMapper mapper;
    private final MealPlanHistory history;
    private final OffPlanService offPlan;

    public DailyMealIntakeService(UserService users, UserRepository accounts, UserMealPlanRepository plans,
                                  DailyMealIntakeRepository intake, PersonalNutritionService nutrition,
                                  EntityManager entities, ObjectMapper mapper, MealPlanHistory history, OffPlanService offPlan) {
        this.offPlan = offPlan;
        this.users = users;
        this.accounts = accounts;
        this.plans = plans;
        this.intake = intake;
        this.nutrition = nutrition;
        this.entities = entities;
        this.mapper = mapper;
        this.history = history;
    }

    @Transactional(readOnly = true)
    public Today onDate(LocalDate requested, Long historyPlan) {
        var user = users.getCurrentUser();
        var today = MealPlanHistory.today();
        var date = requested == null || requested.isAfter(today) ? today : requested;
        var choices = availablePlans(user);
        var previous = historicalPlans(user, date);
        var active = historyPlan != null ? previous.stream().filter(p -> p.getId().equals(historyPlan)).findFirst().orElse(null)
                : date.equals(today) ? activePlan(choices) : previous.stream().findFirst().orElse(null);
        var meals = active == null ? List.<WeeklyMenu.Meal>of() : mealsFor(active, date);
        var entries = active == null
                ? ((previous.isEmpty() || (date.equals(today) && historyPlan == null))
                        ? intake.findAllByUserAndIntakeDate(user, date) : List.<DailyMealIntake>of())
                : intake.findAllByUserAndPlanIdAndIntakeDate(user, active.getId(), date);
        var planned = Totals.ZERO;
        var items = new ArrayList<MealItem>();
        int previousPortions = entries.size();
        for (int i = 0; i < meals.size(); i++) {
            var meal = meals.get(i);
            var revision = revision(meal);
            var totals = Totals.from(meal);
            var eaten = entryFor(entries, i, revision) != null;
            if (eaten) previousPortions--;
            planned = planned.plus(totals);
            items.add(new MealItem(i, revision, meal, totals, eaten));
        }
        var historicalItems = entries.stream().filter(entry -> entry.getMealJson() != null
                && items.stream().noneMatch(item -> item.index() == entry.getMealIndex()
                && item.revision().equals(entry.getMealRevision())))
                .map(entry -> new MealItem(entry.getMealIndex(), entry.getMealRevision(), savedMeal(entry),
                        Totals.from(entry), true)).toList();
        items.addAll(historicalItems);
        var outside = offPlan.on(user, date);
        var offPlanTotals = outside.stream().map(Totals::from).reduce(Totals.ZERO, Totals::plus);
        // Food outside the plan counts towards the day, without warnings and without changing other days.
        var consumed = entries.stream().map(Totals::from).reduce(Totals.ZERO, Totals::plus).plus(offPlanTotals);
        var currentPlan = activePlan(choices);
        boolean canReplace = active != null && currentPlan != null && active.getId().equals(currentPlan.getId());
        return new Today(date, today, choices, previous, active, items, planned, consumed, previousPortions, canReplace,
                outside, offPlanTotals);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean selectPlan(long planId) {
        var user = lockAccount();
        var plan = plans.findOwnedForUpdate(planId, user).filter(UserMealPlan::isListed).orElse(null);
        if (plan == null) return false;
        for (var other : plans.findAllByUserOrderByCreatedAtDesc(user)) {
            if (other.isListed() && !other.getId().equals(planId)) {
                entities.refresh(other, LockModeType.PESSIMISTIC_WRITE);
                other.endIntake(MealPlanHistory.today());
            }
        }
        entities.createQuery("update UserMealPlan p set p.intakeSelected = true where p.id = :id and p.user = :user")
                .setParameter("id", planId).setParameter("user", user).executeUpdate();
        return true;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean mark(long planId, LocalDate date, int index, String revision, boolean eaten) {
        var user = lockAccount();
        var today = MealPlanHistory.today();
        if (date.isAfter(today)) return false;
        var plan = plans.findOwnedForUpdate(planId, user).orElse(null);
        if (plan == null || !inUseOn(plan, date)) return false;
        if (date.equals(today) && plan.isListed()) {
            var active = activePlan(availablePlans(user));
            if (active == null || !Objects.equals(active.getId(), planId)) return false;
        }
        // Portion changes and recipe substitutions also take a write lock on this plan.
        entities.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
        var entries = intake.findAllByUserAndPlanIdAndIntakeDate(user, planId, date);
        var entry = entryFor(entries, index, revision);
        if (!eaten && entry != null) {
            intake.delete(entry);
            return true;
        }
        var meals = mealsFor(plan, date);
        if (index < 0 || index >= meals.size()) return false;
        var meal = meals.get(index);
        if (!revision(meal).equals(revision)) return false;

        if (eaten && entry == null) {
            var totals = Totals.from(meal);
            intake.save(new DailyMealIntake(user, planId, date, index, revision,
                    totals.calories(), totals.protein(), totals.carbs(), totals.fat(), mealJson(meal)));
        }
        return true;
    }

    private User lockAccount() {
        return accounts.lockForLibrary(users.getCurrentUser().getId()).orElseThrow();
    }

    private List<UserMealPlan> availablePlans(User user) {
        return plans.findAllByUserOrderByCreatedAtDesc(user).stream()
                .filter(UserMealPlan::isListed).toList();
    }

    private List<UserMealPlan> historicalPlans(User user, LocalDate date) {
        return plans.findAllByUserOrderByCreatedAtDesc(user).stream()
                .filter(plan -> inUseOn(plan, date) && history.menuOn(plan, date) != null)
                .sorted(Comparator.comparing(UserMealPlan::getId).reversed()).toList();
    }

    private boolean inUseOn(UserMealPlan plan, LocalDate date) {
        return !date.isBefore(plan.getCreatedAt().toLocalDate())
                && (plan.isListed() || (plan.getIntakeEndedOn() != null && !date.isAfter(plan.getIntakeEndedOn())));
    }

    public static UserMealPlan activePlan(List<UserMealPlan> choices) {
        return choices.stream().max(Comparator.comparing(UserMealPlan::isIntakeSelected)
                .thenComparing(plan -> plan.getWeeklyMenu() != null && !plan.getWeeklyMenu().isBlank())
                .thenComparing(UserMealPlan::getId)).orElse(null);
    }

    private List<WeeklyMenu.Meal> mealsFor(UserMealPlan plan, LocalDate date) {
        try {
            var json = history.menuOn(plan, date);
            if (json == null || json.isBlank()) return List.of();
            var days = nutrition.parse(json).days();
            int index = date.getDayOfWeek().getValue() - 1;
            return days != null && index < days.size() && days.get(index).meals() != null
                    ? history.effectiveDay(plan, date, days.get(index)).meals() : List.of();
        } catch (com.fitpulse.exception.FitPulseException ignored) {
            return List.of();
        }
    }

    private static DailyMealIntake entryFor(List<DailyMealIntake> entries, int index, String revision) {
        return entries.stream().filter(entry -> entry.getMealIndex() == index
                && entry.getMealRevision().equals(revision)).findFirst().orElse(null);
    }

    private String revision(WeeklyMenu.Meal meal) {
        try {
            byte[] recipe = mapper.writeValueAsBytes(new MealRevision(meal.recipeCode(), meal.ingredients()));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(recipe));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot compute meal revision", e);
        }
    }

    private record MealRevision(String recipe, List<WeeklyMenu.Ingredient> ingredients) {}

    private String mealJson(WeeklyMenu.Meal meal) {
        try {
            return mapper.writeValueAsString(meal);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot store meal snapshot", e);
        }
    }

    private WeeklyMenu.Meal savedMeal(DailyMealIntake entry) {
        try {
            return mapper.readValue(entry.getMealJson(), WeeklyMenu.Meal.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot read meal snapshot", e);
        }
    }

    public record MealItem(int index, String revision, WeeklyMenu.Meal meal, Totals totals, boolean eaten) {}

    public record Today(LocalDate date, LocalDate today, List<UserMealPlan> choices, List<UserMealPlan> historical,
                        UserMealPlan plan, List<MealItem> meals,
                        Totals planned, Totals consumed, int previousPortions, boolean canReplace,
                        List<OffPlanEntry> offPlan, Totals offPlanTotals) {}

    public record Totals(double calories, double protein, double carbs, double fat) {
        private static final Totals ZERO = new Totals(0, 0, 0, 0);

        private static Totals from(WeeklyMenu.Meal meal) {
            double protein = meal.protein(), carbs = meal.carbs(), fat = meal.fat();
            return new Totals(4 * protein + 4 * carbs + 9 * fat, protein, carbs, fat);
        }

        private static Totals from(OffPlanEntry entry) {
            return new Totals(entry.getCalories(), entry.getProtein(), entry.getCarbs(), entry.getFat());
        }

        private static Totals from(DailyMealIntake entry) {
            return new Totals(entry.getCalories(), entry.getProtein(), entry.getCarbs(), entry.getFat());
        }

        private Totals plus(Totals other) {
            return new Totals(calories + other.calories, protein + other.protein, carbs + other.carbs, fat + other.fat);
        }

    }
}
