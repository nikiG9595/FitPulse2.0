package com.fitpulse.repository;

import com.fitpulse.model.entity.OffPlanEntry;
import com.fitpulse.model.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface OffPlanEntryRepository extends JpaRepository<OffPlanEntry, Long> {
    List<OffPlanEntry> findAllByUserAndDateOrderByTimeAscIdAsc(User user, LocalDate date);
    List<OffPlanEntry> findTop100ByUserAndDateGreaterThanEqualOrderByCreatedAtDescIdDesc(User user, LocalDate from);
    Optional<OffPlanEntry> findByIdAndUser(Long id, User user);
}
