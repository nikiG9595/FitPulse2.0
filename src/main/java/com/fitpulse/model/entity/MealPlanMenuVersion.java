package com.fitpulse.model.entity;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "meal_plan_menu_history")
@IdClass(MealPlanMenuVersion.Key.class)
public class MealPlanMenuVersion {
    @Id private Long planId;
    @Id private LocalDate changedOn;
    @Lob @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String menuJson;

    protected MealPlanMenuVersion() {}

    public MealPlanMenuVersion(Long planId, LocalDate changedOn, String menuJson) {
        this.planId = planId;
        this.changedOn = changedOn;
        this.menuJson = menuJson;
    }

    public record Key(Long planId, LocalDate changedOn) implements java.io.Serializable {}
}
