package com.fitpulse.model.entity;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/** Food eaten outside the meal plan ("+ Добави извън режима"). The values are totals for the eaten amount. */
@Entity
@Table(name = "off_plan_entries", indexes = @Index(name = "idx_off_plan_entries_user_date", columnList = "user_id, entry_date"))
public class OffPlanEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;
    @Column(name = "entry_date", nullable = false)
    private LocalDate date;
    @Column(name = "entry_time", nullable = false)
    private LocalTime time;
    @Column(nullable = false, length = 150)
    private String name;
    private double grams;
    private double calories;
    private double protein;
    private double carbs;
    private double fat;
    @Column(nullable = false, length = 120)
    private String source;
    @Column(name = "source_ref", nullable = false, length = 80)
    private String sourceRef;
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected OffPlanEntry() {}

    public OffPlanEntry(User user, LocalDate date, LocalTime time, String name, double grams, double calories,
                        double protein, double carbs, double fat, String source, String sourceRef, LocalDateTime createdAt) {
        this.user = user;
        this.date = date;
        this.time = time;
        this.name = name;
        this.grams = grams;
        this.calories = calories;
        this.protein = protein;
        this.carbs = carbs;
        this.fat = fat;
        this.source = source;
        this.sourceRef = sourceRef;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public LocalDate getDate() { return date; }
    public LocalTime getTime() { return time; }
    public String getName() { return name; }
    public double getGrams() { return grams; }
    public double getCalories() { return calories; }
    public double getProtein() { return protein; }
    public double getCarbs() { return carbs; }
    public double getFat() { return fat; }
    public String getSource() { return source; }
    public String getSourceRef() { return sourceRef; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
