package com.fitpulse.repository;

import com.fitpulse.model.entity.AdminSectionSeen;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AdminSectionSeenRepository extends JpaRepository<AdminSectionSeen, Long> {
    List<AdminSectionSeen> findByAdminId(UUID adminId);
}
