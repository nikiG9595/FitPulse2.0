package com.fitpulse.model.entity;

import jakarta.persistence.*;

/** A catalog food the user does not eat ("Не ям"). */
@Entity
@Table(name = "user_excluded_foods", uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "food_code"}))
public class ExcludedFood {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;
    @Column(name = "food_code", nullable = false, length = 80)
    private String foodCode;

    protected ExcludedFood() {}

    public ExcludedFood(User user, String foodCode) {
        this.user = user;
        this.foodCode = foodCode;
    }

    public String getFoodCode() { return foodCode; }
}
