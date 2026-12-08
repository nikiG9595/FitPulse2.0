package com.fitpulse.model.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** A food of the USDA SR Legacy catalog (V41, read-only). Values are per 100 g. */
@Entity
@Immutable
@Table(name = "food_catalog", uniqueConstraints = @UniqueConstraint(name = "uq_food_catalog_source", columnNames = {"source", "source_id"}),
        indexes = @Index(name = "idx_food_catalog_name_bg", columnList = "name_bg"))
public class FoodCatalogItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 40)
    private String source;
    @Column(name = "source_id", nullable = false, length = 20)
    private String sourceId;
    @Column(name = "source_date", nullable = false)
    private LocalDate sourceDate;
    @Column(name = "name_en", nullable = false, length = 255)
    private String nameEn;
    @Column(name = "name_bg", length = 150)
    private String nameBg;
    @Column(length = 500)
    private String synonyms;
    @Column(length = 80)
    private String category;
    @Column(nullable = false, precision = 7, scale = 2)
    private BigDecimal kcal;
    @Column(nullable = false, precision = 6, scale = 2)
    private BigDecimal protein;
    @Column(nullable = false, precision = 6, scale = 2)
    private BigDecimal carbs;
    @Column(nullable = false, precision = 6, scale = 2)
    private BigDecimal fat;
    @OneToMany(mappedBy = "food")
    @OrderBy("sortOrder")
    private List<FoodCatalogPortion> portions = new ArrayList<>();

    protected FoodCatalogItem() {}

    public Long getId() { return id; }
    public String getSource() { return source; }
    public String getSourceId() { return sourceId; }
    public LocalDate getSourceDate() { return sourceDate; }
    public String getNameEn() { return nameEn; }
    public String getNameBg() { return nameBg; }
    public String getSynonyms() { return synonyms; }
    public String getCategory() { return category; }
    public BigDecimal getKcal() { return kcal; }
    public BigDecimal getProtein() { return protein; }
    public BigDecimal getCarbs() { return carbs; }
    public BigDecimal getFat() { return fat; }
    public List<FoodCatalogPortion> getPortions() { return portions; }
}
