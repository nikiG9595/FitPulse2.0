package com.fitpulse.service;

import com.fitpulse.exception.FitPulseException;
import com.fitpulse.model.entity.ExcludedFood;
import com.fitpulse.model.entity.Food;
import com.fitpulse.repository.ExcludedFoodRepository;
import com.fitpulse.repository.FoodRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/** The "Не ям" list: foods the user does not eat, kept out of their meal plans. */
@Service
public class FoodExclusionService {
    private final ExcludedFoodRepository excluded;
    private final FoodRepository foods;
    private final UserService users;
    private final MealReplacementService replacements;

    public FoodExclusionService(ExcludedFoodRepository excluded, FoodRepository foods, UserService users,
                                MealReplacementService replacements) {
        this.excluded = excluded;
        this.foods = foods;
        this.users = users;
        this.replacements = replacements;
    }

    /** Catalog foods grouped by category, in catalog order. */
    @Transactional(readOnly = true)
    public Map<String, List<Food>> catalog() {
        return foods.findAllByOrderByCategoryAscNameAsc().stream()
                .collect(Collectors.groupingBy(Food::getCategory, LinkedHashMap::new, Collectors.toList()));
    }

    @Transactional(readOnly = true)
    public Set<String> current() {
        return excluded.findAllByUser(users.getCurrentUser()).stream().map(ExcludedFood::getFoodCode)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** Stores the new list and adjusts the user's plans. Removing a food does not undo earlier swaps. */
    @Transactional
    public MealReplacementService.ExclusionResult save(Collection<String> codes) {
        var user = users.getCurrentUser();
        Set<String> requested = codes == null ? Set.of() : new HashSet<>(codes);
        var known = foods.findAll().stream().map(Food::getCode).collect(Collectors.toSet());
        if (!known.containsAll(requested)) throw new FitPulseException("Избраната храна не е намерена.");
        var stored = excluded.findAllByUser(user);
        stored.stream().filter(e -> !requested.contains(e.getFoodCode())).forEach(excluded::delete);
        var existing = stored.stream().map(ExcludedFood::getFoodCode).collect(Collectors.toSet());
        requested.stream().filter(code -> !existing.contains(code)).sorted()
                .forEach(code -> excluded.save(new ExcludedFood(user, code)));
        excluded.flush();
        return replacements.applyExclusions(user);
    }

    /** Applies the stored list again, e.g. to a newly started plan. */
    @Transactional
    public MealReplacementService.ExclusionResult reapply() {
        return replacements.applyExclusions(users.getCurrentUser());
    }
}
