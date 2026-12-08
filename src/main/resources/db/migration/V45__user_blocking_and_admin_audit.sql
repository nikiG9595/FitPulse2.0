-- Administration of users: blocking (with a reason only admins see), last sign-in, permanent deletion and an audit log.

ALTER TABLE users ADD COLUMN blocked BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN blocked_reason VARCHAR(500) NULL;
ALTER TABLE users ADD COLUMN blocked_at DATETIME(6) NULL;
ALTER TABLE users ADD COLUMN last_login_at DATETIME(6) NULL;

-- A deleted user's public gym comments stay, shown as "Изтрит потребител": the author link becomes NULL.
ALTER TABLE reviews MODIFY user_id BINARY(16) NULL;
ALTER TABLE review_reports MODIFY reporter_id BINARY(16) NULL;

-- Who blocked, unblocked or deleted whom, when and why. Plain copies of the names (no foreign keys),
-- so the entry outlives both accounts.
CREATE TABLE admin_audit_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6) NOT NULL,
    action VARCHAR(20) NOT NULL,
    actor_id BINARY(16) NULL,
    actor_username VARCHAR(30) NOT NULL,
    target_id BINARY(16) NULL,
    target_username VARCHAR(30) NOT NULL,
    reason VARCHAR(500) NULL,
    PRIMARY KEY (id),
    INDEX ix_admin_audit_created (created_at)
);
