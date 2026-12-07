package com.fitpulse.model.entity;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDate;

@Entity
@Table(name = "personal_meal_overrides")
@IdClass(PersonalMealOverride.Key.class)
public class PersonalMealOverride {
    public record Key(Long planId, LocalDate mealDate, int mealIndex) implements Serializable {}

    @Id private Long planId;
    @Id private LocalDate mealDate;
    @Id private int mealIndex;
    @Lob @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String mealJson;

    protected PersonalMealOverride() {}

    public PersonalMealOverride(Key key, String mealJson) {
        this.planId = key.planId();
        this.mealDate = key.mealDate();
        this.mealIndex = key.mealIndex();
        this.mealJson = mealJson;
    }

    public LocalDate getMealDate() { return mealDate; }
    public int getMealIndex() { return mealIndex; }
    public String getMealJson() { return mealJson; }
    public void setMealJson(String mealJson) { this.mealJson = mealJson; }
}

