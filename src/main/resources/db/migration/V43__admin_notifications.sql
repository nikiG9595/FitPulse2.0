-- Admin notifications (the red dot on the bell): what is new since an admin last opened each admin section.
-- Registration time of users; existing accounts stay NULL, so they never count as new.
ALTER TABLE users ADD COLUMN created_at DATETIME(6) NULL;

-- When each admin last opened each section (USERS, MESSAGES, REVIEWS, SUGGESTIONS).
CREATE TABLE admin_section_seen (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_id BINARY(16) NOT NULL,
    section VARCHAR(30) NOT NULL,
    seen_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_admin_section_seen UNIQUE (admin_id, section),
    CONSTRAINT fk_admin_section_seen_user FOREIGN KEY (admin_id) REFERENCES users(id) ON DELETE CASCADE
);

-- Existing admins start now: only what arrives after this migration is "new".
INSERT INTO admin_section_seen (admin_id, section, seen_at)
SELECT u.id, s.section, NOW(6)
FROM users u
CROSS JOIN (SELECT 'USERS' AS section UNION ALL SELECT 'MESSAGES' UNION ALL SELECT 'REVIEWS' UNION ALL SELECT 'SUGGESTIONS') s
WHERE u.role = 'ADMIN';
