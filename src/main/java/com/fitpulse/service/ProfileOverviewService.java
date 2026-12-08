package com.fitpulse.service;

import com.fitpulse.model.entity.UserMealPlan;
import com.fitpulse.model.entity.UserProgram;
import com.fitpulse.repository.ExcludedFoodRepository;
import com.fitpulse.repository.FavoriteGymRepository;
import com.fitpulse.repository.UserMealPlanRepository;
import com.fitpulse.repository.UserProgramRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** The compact profile page: "Моят прогрес", "Моят план" and "Любими" in one read. */
@Service
public class ProfileOverviewService {
    private final UserService users;
    private final ProgressDashboardService progress;
    private final UserProgramRepository programs;
    private final UserMealPlanRepository mealPlans;
    private final ExcludedFoodRepository excludedFoods;
    private final FavoriteGymRepository favorites;

    public ProfileOverviewService(UserService users, ProgressDashboardService progress, UserProgramRepository programs,
                                  UserMealPlanRepository mealPlans, ExcludedFoodRepository excludedFoods,
                                  FavoriteGymRepository favorites) {
        this.users = users;
        this.progress = progress;
        this.programs = programs;
        this.mealPlans = mealPlans;
        this.excludedFoods = excludedFoods;
        this.favorites = favorites;
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        var user = users.getCurrentUser();
        var summary = progress.profileProgress();
        var program = programs.findAllByUserOrderByCreatedAtDesc(user).stream()
                .filter(p -> p.isListed() && p.isActive()).findFirst().orElse(null);
        var plan = DailyMealIntakeService.activePlan(mealPlans.findAllByUserOrderByCreatedAtDesc(user).stream()
                .filter(UserMealPlan::isListed).toList());
        return new Overview(summary.weightChange(), summary.workoutsThisMonth(), program, plan,
                excludedFoods.findAllByUser(user).size(), favorites.findAllByUserOrderByCreatedAtDesc(user).size());
    }

    public record Overview(BigDecimal weightChange, long workoutsThisMonth, UserProgram activeProgram,
                           UserMealPlan activePlan, int excludedFoods, int favoriteGyms) {
        public static Overview empty() {
            return new Overview(null, 0, null, null, 0, 0);
        }
    }
}
