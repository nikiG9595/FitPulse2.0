package com.fitpulse.model.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;

/** A standard portion of a catalog food (V41, read-only), e.g. "1 бр. голям" = 50 g. */
@Entity
@Immutable
@Table(name = "food_catalog_portions")
public class FoodCatalogPortion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "food_id", foreignKey = @ForeignKey(name = "fk_food_catalog_portions_food"))
    private FoodCatalogItem food;
    @Column(name = "label_en", nullable = false, length = 150)
    private String labelEn;
    @Column(name = "label_bg", length = 150)
    private String labelBg;
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal grams;
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected FoodCatalogPortion() {}

    public String getLabelEn() { return labelEn; }
    public String getLabelBg() { return labelBg; }
    public BigDecimal getGrams() { return grams; }
    public int getSortOrder() { return sortOrder; }
}
