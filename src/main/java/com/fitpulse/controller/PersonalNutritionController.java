package com.fitpulse.controller;

import com.fitpulse.service.PersonalNutritionService;
import com.fitpulse.service.MealReplacementService;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/meal-plans/my/{id}")
public class PersonalNutritionController {
    private final PersonalNutritionService nutrition;

    private final MealReplacementService replacements;

    public PersonalNutritionController(PersonalNutritionService nutrition, MealReplacementService replacements) {
        this.nutrition = nutrition;
        this.replacements = replacements;
    }

    @GetMapping
    public String details(@PathVariable Long id, Model m, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store, max-age=0");
        response.setHeader("Pragma", "no-cache");
        var plan = nutrition.owned(id);
        m.addAttribute("plan", plan);
        var baseMenu = nutrition.menu(plan);
        m.addAttribute("menu", nutrition.upcomingMenu(plan, baseMenu));
        m.addAttribute("baseMenu", baseMenu);
        m.addAttribute("replacementsAvailable", replacements.isActive(plan));
        return "programs/personal-meal";
    }

    @PostMapping("/name")
    public String rename(@PathVariable Long id, @RequestParam String name, RedirectAttributes flash) {
        nutrition.rename(id, name);
        flash.addFlashAttribute("success", "Името на личния режим е запазено.");
        return "redirect:/meal-plans/my/" + id;
    }

    @GetMapping("/recipe")
    public String recipe(@PathVariable Long id, @RequestParam int day, @RequestParam int meal, Model m) {
        m.addAttribute("cookingMeal", nutrition.mealAt(id, day, meal));
        m.addAttribute("returnPath", "/meal-plans/my/" + id + "#menu-meal-" + day + "-" + meal);
        m.addAttribute("personal", true);
        return "programs/recipe";
    }

    @PostMapping("/ingredients/{day}/{meal}/{item}")
    public org.springframework.http.ResponseEntity<?> grams(@PathVariable Long id, @PathVariable int day, @PathVariable int meal, @PathVariable int item, @RequestParam BigDecimal grams, jakarta.servlet.http.HttpServletRequest request) {
        nutrition.changeGrams(id, day, meal, item, grams);
        if (java.util.Optional.ofNullable(request.getHeader("Accept")).orElse("").contains("application/json"))
            return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(nutrition.savedTotals(id, day, meal, grams));
        return org.springframework.http.ResponseEntity.status(303).location(java.net.URI.create(request.getContextPath() + "/meal-plans/my/" + id + "#menu-meal-" + day + "-" + meal)).build();
    }

    @GetMapping({"/substitutions", "/meal-replacements"})
    public String replacementPreview(@PathVariable Long id, @RequestParam(required = false) Integer day,
            @RequestParam int meal, @RequestParam(required = false) Integer item,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean fragment,
            Model model, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        model.addAttribute("planId", id);
        model.addAttribute("mealIndex", meal);
        model.addAttribute("itemIndex", item);
        model.addAttribute("q", q);
        model.addAttribute("preview", replacements.preview(id, new MealReplacementService.Target(date, day, meal, item), q));
        return fragment ? "programs/replacement :: content" : "programs/replacement";
    }

    @PostMapping({"/substitutions", "/meal-replacements"})
    public org.springframework.http.ResponseEntity<Void> confirmReplacement(@PathVariable Long id,
            @RequestParam int meal, @RequestParam(required = false) Integer item,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam String code, @RequestParam String token, @RequestParam MealReplacementService.Scope scope,
            @RequestParam(defaultValue = "false") boolean fragment, jakarta.servlet.http.HttpServletRequest request) {
        replacements.confirm(id, new MealReplacementService.Target(date, null, meal, item), code, token, scope);
        if (fragment) return org.springframework.http.ResponseEntity.noContent().build();
        return org.springframework.http.ResponseEntity.status(303)
                .location(java.net.URI.create(request.getContextPath() + "/meal-plans/my/" + id
                        + "#menu-meal-" + (date.getDayOfWeek().getValue() - 1) + "-" + meal)).build();
    }

    @GetMapping("/shopping")
    public String shopping(@PathVariable Long id, @RequestParam(required = false) List<Integer> days,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            Model m, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        var plan = nutrition.owned(id);
        m.addAttribute("plan", plan);
        m.addAttribute("shopping", nutrition.shopping(id, days, from));
        return "programs/shopping";
    }

    @PostMapping("/shopping/reset")
    public String resetShopping(@PathVariable Long id, @RequestParam(required = false) List<Integer> days,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {
        var selected = nutrition.resetShopping(id, days, from);
        return "redirect:/meal-plans/my/" + id + "/shopping" + "?from=" + (from == null ? com.fitpulse.service.MealPlanHistory.today() : from) + "&days=" + String.join(",", selected.stream().map(String::valueOf).toList());
    }

    @PostMapping("/shopping/check")
    public org.springframework.http.ResponseEntity<?> check(@PathVariable Long id, @RequestParam(required = false) List<Integer> days,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam String scope, @RequestParam String foodCode, @RequestParam(defaultValue = "false") boolean checked, jakarta.servlet.http.HttpServletRequest request) {
        nutrition.check(id, days, from, scope, foodCode, checked);
        if (java.util.Optional.ofNullable(request.getHeader("Accept")).orElse("").contains("application/json"))
            return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of("saved", true, "checked", checked));
        return org.springframework.http.ResponseEntity.status(303).location(java.net.URI.create(request.getContextPath() + "/meal-plans/my/" + id + "/shopping?from=" + (from == null ? com.fitpulse.service.MealPlanHistory.today() : from) + "&days=" + String.join(",", nutrition.shopping(id, days, from).days().stream().map(String::valueOf).toList()))).build();
    }
}
