package com.fitpulse.model.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

/** When an admin last opened an admin section; anything created after that is "new" for them. */
@Entity
@Table(name = "admin_section_seen", uniqueConstraints = @UniqueConstraint(columnNames = {"admin_id", "section"}))
public class AdminSectionSeen {
    public enum Section { USERS, MESSAGES, REVIEWS, SUGGESTIONS }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_id", nullable = false)
    private UUID adminId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Section section;

    @Column(name = "seen_at", nullable = false)
    private LocalDateTime seenAt;

    protected AdminSectionSeen() {}

    public AdminSectionSeen(UUID adminId, Section section, LocalDateTime seenAt) {
        this.adminId = adminId;
        this.section = section;
        this.seenAt = seenAt;
    }

    public Section getSection() { return section; }
    public LocalDateTime getSeenAt() { return seenAt; }
    public void setSeenAt(LocalDateTime seenAt) { this.seenAt = seenAt; }
}
