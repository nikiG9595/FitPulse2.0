package com.fitpulse.service;

import com.fitpulse.model.entity.OffPlanEntry;
import com.fitpulse.model.entity.User;
import com.fitpulse.repository.OffPlanEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Food eaten outside the meal plan. It counts towards the day's calories and macros, without warnings and
 * without changing the next days. Every read and change is limited to the signed-in user's own entries.
 */
@Service
public class OffPlanService {
    private static final ZoneId ZONE = ZoneId.of("Europe/Sofia");
    private static final int RECENT = 6;
    private static final int RECENT_DAYS = 30;

    private final UserService users;
    private final OffPlanEntryRepository entries;

    public OffPlanService(UserService users, OffPlanEntryRepository entries) {
        this.users = users;
        this.entries = entries;
    }

    /** Values per 100 g and the eaten grams; the totals are calculated here. */
    public record NewEntry(LocalDate date, String name, Double grams, Double kcal, Double protein, Double carbs, Double fat,
                           String sourceRef) {}

    @Transactional
    public Optional<OffPlanEntry> add(NewEntry input) {
        var user = users.getCurrentUser();
        LocalDate today = MealPlanHistory.today();
        LocalDate date = input.date() == null ? today : input.date();
        String name = input.name() == null ? "" : input.name().strip().replaceAll("\\s+", " ");
        String ref = input.sourceRef() == null ? "manual" : input.sourceRef().strip();
        if (date.isAfter(today) || date.isBefore(today.minusYears(1)) || name.isEmpty() || name.length() > 150
                || !valid(input.grams(), 1, 5000) || !valid(input.kcal(), 0, 950) || !valid(input.protein(), 0, 100)
                || !valid(input.carbs(), 0, 100) || !valid(input.fat(), 0, 100)
                || input.protein() + input.carbs() + input.fat() > 101
                || !ref.matches("(?:extra|usda|off):[A-Za-z0-9_-]{1,40}|manual")) {
            return Optional.empty();
        }
        double factor = input.grams() / 100.0;
        var entry = new OffPlanEntry(user, date, LocalTime.now(ZONE).truncatedTo(ChronoUnit.MINUTES), name, round(input.grams()),
                round(input.kcal() * factor), round(input.protein() * factor), round(input.carbs() * factor), round(input.fat() * factor),
                source(ref), ref, LocalDateTime.now(ZONE));
        return Optional.of(entries.save(entry));
    }

    /** Adds one of the user's earlier entries again ("Скорошни"). */
    @Transactional
    public boolean repeat(long id, LocalDate date) {
        var user = users.getCurrentUser();
        LocalDate today = MealPlanHistory.today();
        LocalDate day = date == null ? today : date;
        if (day.isAfter(today) || day.isBefore(today.minusYears(1))) return false;
        var original = entries.findByIdAndUser(id, user).orElse(null);
        if (original == null) return false;
        entries.save(new OffPlanEntry(user, day, LocalTime.now(ZONE).truncatedTo(ChronoUnit.MINUTES), original.getName(),
                original.getGrams(), original.getCalories(), original.getProtein(), original.getCarbs(), original.getFat(),
                original.getSource(), original.getSourceRef(), LocalDateTime.now(ZONE)));
        return true;
    }

    @Transactional
    public boolean delete(long id) {
        var entry = entries.findByIdAndUser(id, users.getCurrentUser()).orElse(null);
        if (entry == null) return false;
        entries.delete(entry);
        return true;
    }

    @Transactional(readOnly = true)
    public List<OffPlanEntry> on(LocalDate date) {
        return on(users.getCurrentUser(), date);
    }

    List<OffPlanEntry> on(User user, LocalDate date) {
        return entries.findAllByUserAndDateOrderByTimeAscIdAsc(user, date);
    }

    /**
     * Up to 6 different foods eaten in the last 30 days, newest first. A food appears once (its latest amount),
     * whatever the amount. The page shows 3 and "Виж още" reveals the rest.
     */
    @Transactional(readOnly = true)
    public List<OffPlanEntry> recent() {
        var seen = new HashSet<String>();
        var result = new ArrayList<OffPlanEntry>();
        LocalDate from = LocalDate.now(ZONE).minusDays(RECENT_DAYS - 1);
        for (var entry : entries.findTop100ByUserAndDateGreaterThanEqualOrderByCreatedAtDescIdDesc(users.getCurrentUser(), from)) {
            if (seen.add(entry.getName().strip().toLowerCase(Locale.ROOT))) result.add(entry);
            if (result.size() == RECENT) break;
        }
        return result;
    }

    static String source(String ref) {
        if (ref.startsWith("extra:")) return FoodSearchService.EXTRA_SOURCE;
        if (ref.startsWith("usda:")) return FoodSearchService.USDA_SOURCE;
        if (ref.startsWith("off:")) return OpenFoodFactsClient.SOURCE;
        return "Въведено ръчно от етикета";
    }

    private static boolean valid(Double value, double min, double max) {
        return value != null && Double.isFinite(value) && value >= min && value <= max;
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
