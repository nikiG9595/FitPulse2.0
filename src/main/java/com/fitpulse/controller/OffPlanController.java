package com.fitpulse.controller;

import com.fitpulse.service.FoodSearchService;
import com.fitpulse.service.OffPlanService;
import com.fitpulse.service.OpenFoodFactsClient;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** "+ Добави извън режима": search, barcode, save, delete and repeat. JSON for daily-intake's dialog. */
@RestController
@RequestMapping("/meal-plans/off-plan")
public class OffPlanController {
    private final FoodSearchService search;
    private final OpenFoodFactsClient openFoodFacts;
    private final OffPlanService offPlan;

    public OffPlanController(FoodSearchService search, OpenFoodFactsClient openFoodFacts, OffPlanService offPlan) {
        this.search = search;
        this.openFoodFacts = openFoodFacts;
        this.offPlan = offPlan;
    }

    @GetMapping("/search")
    public ResponseEntity<FoodSearchService.SearchResult> search(@RequestParam(defaultValue = "") String q) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(search.search(q));
    }

    @GetMapping("/barcode/{code}")
    public ResponseEntity<FoodSearchService.Food> barcode(@PathVariable String code) {
        if (!OpenFoodFactsClient.isBarcode(code)) return ResponseEntity.badRequest().build();
        return openFoodFacts.product(code).map(food -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(food))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    public record Recent(long id, String name, double grams, double calories) {}

    @GetMapping("/recent")
    public ResponseEntity<List<Recent>> recent() {
        var recent = offPlan.recent().stream().map(e -> new Recent(e.getId(), e.getName(), e.getGrams(), e.getCalories())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(recent);
    }

    @PostMapping
    public ResponseEntity<Void> add(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                    @RequestParam String name, @RequestParam Double grams, @RequestParam Double kcal,
                                    @RequestParam(defaultValue = "0") Double protein, @RequestParam(defaultValue = "0") Double carbs,
                                    @RequestParam(defaultValue = "0") Double fat, @RequestParam(defaultValue = "manual") String sourceRef) {
        var saved = offPlan.add(new OffPlanService.NewEntry(date, name, grams, kcal, protein, carbs, fat, sourceRef));
        return ResponseEntity.status(saved.isPresent() ? HttpStatus.NO_CONTENT : HttpStatus.BAD_REQUEST).build();
    }

    @PostMapping("/{id}/repeat")
    public ResponseEntity<Void> repeat(@PathVariable long id,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.status(offPlan.repeat(id, date) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        return ResponseEntity.status(offPlan.delete(id) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
    }
}
