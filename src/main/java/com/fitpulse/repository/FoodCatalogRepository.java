package com.fitpulse.repository;

import com.fitpulse.model.entity.FoodCatalogItem;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface FoodCatalogRepository extends JpaRepository<FoodCatalogItem, Long> {
    /** Foods with a Bulgarian name whose name or synonyms contain the given lower-case text. */
    @Query("select f from FoodCatalogItem f where f.nameBg is not null and (lower(f.nameBg) like concat('%', :text, '%') "
            + "or lower(f.synonyms) like concat('%', :text, '%'))")
    List<FoodCatalogItem> findBulgarianContaining(@Param("text") String text);

    /** English name search, for Latin input that has no Bulgarian match. */
    @Query("select f from FoodCatalogItem f where lower(f.nameEn) like concat('%', :text, '%') order by length(f.nameEn)")
    List<FoodCatalogItem> findEnglishContaining(@Param("text") String text, Pageable page);
}
