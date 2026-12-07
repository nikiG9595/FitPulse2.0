package com.fitpulse.controller;

import com.fitpulse.service.FoodExclusionService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
public class ExcludedFoodController {
    private final FoodExclusionService exclusions;

    public ExcludedFoodController(FoodExclusionService exclusions) {
        this.exclusions = exclusions;
    }

    @GetMapping("/profile/foods")
    public String page(Model model, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        model.addAttribute("catalog", exclusions.catalog());
        model.addAttribute("excluded", exclusions.current());
        return "profile-foods";
    }

    @PostMapping("/profile/foods")
    public String save(@RequestParam(name = "food", required = false) List<String> foods, RedirectAttributes flash) {
        var result = exclusions.save(foods);
        flash.addFlashAttribute("exclusionSaved", true);
        flash.addFlashAttribute("exclusionChanged", result.changedMeals());
        flash.addFlashAttribute("exclusionUnresolved", result.unresolved());
        return "redirect:/profile/foods";
    }
}
