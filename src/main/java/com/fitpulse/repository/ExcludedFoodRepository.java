package com.fitpulse.repository;

import com.fitpulse.model.entity.ExcludedFood;
import com.fitpulse.model.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExcludedFoodRepository extends JpaRepository<ExcludedFood, Long> {
    List<ExcludedFood> findAllByUser(User user);
}
