package com.fitpulse.repository;

import com.fitpulse.model.entity.AdminAuditEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AdminAuditEntryRepository extends JpaRepository<AdminAuditEntry, Long> {
    List<AdminAuditEntry> findTop50ByOrderByCreatedAtDescIdDesc();
}
