package com.fitpulse.service;

import com.fitpulse.model.entity.UserMealPlan;
import com.fitpulse.model.entity.MealPlanMenuVersion;
import com.fitpulse.model.entity.PersonalMealOverride;
import com.fitpulse.model.dto.WeeklyMenu;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

@Component
public class MealPlanHistory {
    private final EntityManager entities;
    private final ObjectMapper mapper;

    public MealPlanHistory(EntityManager entities, ObjectMapper mapper) {
        this.entities = entities;
        this.mapper = mapper;
    }

    public WeeklyMenu.Day effectiveDay(UserMealPlan plan, LocalDate date, WeeklyMenu.Day base) {
        var overrides = entities.createQuery("""
                select o from PersonalMealOverride o where o.planId = :plan and o.mealDate = :date
                """, PersonalMealOverride.class).setParameter("plan", plan.getId()).setParameter("date", date).getResultList();
        if (overrides.isEmpty()) return base;
        var meals = new java.util.ArrayList<>(base.meals());
        for (var override : overrides) {
            int index = override.getMealIndex();
            if (index >= 0 && index < meals.size()) {
                try { meals.set(index, mapper.readValue(override.getMealJson(), WeeklyMenu.Meal.class)); }
                catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
            }
        }
        return new WeeklyMenu.Day(base.title(), java.util.List.copyOf(meals));
    }

    void saveOverride(UserMealPlan plan, LocalDate date, int index, WeeklyMenu.Meal meal) {
        var key = new PersonalMealOverride.Key(plan.getId(), date, index);
        var row = entities.find(PersonalMealOverride.class, key);
        if (meal == null) {
            if (row != null) entities.remove(row);
            return;
        }
        try {
            String json = mapper.writeValueAsString(meal);
            if (row == null) entities.persist(new PersonalMealOverride(key, json));
            else row.setMealJson(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    public record DayOverride(LocalDate date, int index, WeeklyMenu.Meal meal) {}

    /** Single-day meal replacements on or after the given date. */
    java.util.List<DayOverride> overridesFrom(UserMealPlan plan, LocalDate from) {
        return entities.createQuery("""
                select o from PersonalMealOverride o where o.planId = :plan and o.mealDate >= :from order by o.mealDate, o.mealIndex
                """, PersonalMealOverride.class).setParameter("plan", plan.getId()).setParameter("from", from).getResultList()
                .stream().map(o -> {
                    try { return new DayOverride(o.getMealDate(), o.getMealIndex(), mapper.readValue(o.getMealJson(), WeeklyMenu.Meal.class)); }
                    catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
                }).toList();
    }

    public static LocalDate today() { return LocalDate.now(ZoneId.of("Europe/Sofia")); }

    String originalMenu(UserMealPlan plan) {
        if (plan.getOriginalWeeklyMenu() != null) return plan.getOriginalWeeklyMenu();
        return entities.createQuery("""
                select v.menuJson from MealPlanMenuVersion v where v.planId = :id order by v.changedOn
                """, String.class).setParameter("id", plan.getId()).setMaxResults(1).getResultList().stream()
                .findFirst().orElse(plan.getWeeklyMenu());
    }

    // The caller holds the plan lock. Keep the first version changed on each day.
    public void beforeChange(UserMealPlan plan) {
        if (plan.getWeeklyMenu() == null || plan.getWeeklyMenu().isBlank()) return;
        var date = today();
        if (entities.find(MealPlanMenuVersion.class, new MealPlanMenuVersion.Key(plan.getId(), date)) == null) {
            entities.persist(new MealPlanMenuVersion(plan.getId(), date, plan.getWeeklyMenu()));
        }
    }

    public String menuOn(UserMealPlan plan, LocalDate date) {
        if (!date.isBefore(today())) return plan.getWeeklyMenu();
        return entities.createQuery("select v.menuJson from MealPlanMenuVersion v where v.planId=:id and v.changedOn>:date order by v.changedOn", String.class)
                .setParameter("id", plan.getId()).setParameter("date", date).setMaxResults(1).getResultList().stream()
                .findFirst().orElse(plan.getWeeklyMenu());
    }
}
