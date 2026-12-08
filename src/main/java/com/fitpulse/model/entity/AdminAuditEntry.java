package com.fitpulse.model.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

/** One administrator action on a user account: who did it, when, to whom and why. Names are copies, so entries outlive the accounts. */
@Entity
@Table(name = "admin_audit_log", indexes = @Index(name = "ix_admin_audit_created", columnList = "created_at"))
public class AdminAuditEntry {
    public enum Action { BLOCK, UNBLOCK, DELETE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Action action;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_username", nullable = false, length = 30)
    private String actorUsername;

    @Column(name = "target_id")
    private UUID targetId;

    @Column(name = "target_username", nullable = false, length = 30)
    private String targetUsername;

    @Column(length = 500)
    private String reason;

    protected AdminAuditEntry() {
    }

    public AdminAuditEntry(Action action, User actor, User target, String reason, LocalDateTime at) {
        this.action = action;
        this.actorId = actor.getId();
        this.actorUsername = actor.getUsername();
        this.targetId = target.getId();
        this.targetUsername = target.getUsername();
        this.reason = reason;
        this.createdAt = at;
    }

    public Long getId() { return id; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public Action getAction() { return action; }
    public UUID getActorId() { return actorId; }
    public String getActorUsername() { return actorUsername; }
    public UUID getTargetId() { return targetId; }
    public String getTargetUsername() { return targetUsername; }
    public String getReason() { return reason; }
}
