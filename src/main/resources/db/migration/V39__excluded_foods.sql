-- Foods a user does not eat ("Не ям"). Plans are adjusted to avoid them.
CREATE TABLE user_excluded_foods (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BINARY(16) NOT NULL,
    food_code VARCHAR(80) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_user_excluded_foods UNIQUE (user_id, food_code),
    CONSTRAINT fk_user_excluded_foods_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
