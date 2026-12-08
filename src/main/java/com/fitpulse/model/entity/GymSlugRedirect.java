package com.fitpulse.model.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** An old gym address (slug) that now leads to a renamed gym, e.g. rhea-sport-beauty-ruse → adeo-performance-ruse. */
@Entity
@Table(name = "gym_slug_redirects")
public class GymSlugRedirect {
    @Id
    @Column(name = "old_slug", length = 180)
    private String oldSlug;

    @ManyToOne(optional = false)
    @JoinColumn(name = "gym_id")
    private Gym gym;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected GymSlugRedirect() {
    }

    public GymSlugRedirect(String oldSlug, Gym gym) {
        this.oldSlug = oldSlug;
        this.gym = gym;
        this.createdAt = LocalDateTime.now();
    }

    public String getOldSlug() { return oldSlug; }
    public Gym getGym() { return gym; }
}
