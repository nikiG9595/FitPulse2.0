ALTER TABLE user_meal_plans ADD COLUMN intake_ended_on DATE;
ALTER TABLE daily_meal_intake ADD COLUMN meal_json LONGTEXT;

CREATE TABLE meal_plan_menu_history (
    plan_id BIGINT NOT NULL,
    changed_on DATE NOT NULL,
    menu_json LONGTEXT NOT NULL,
    PRIMARY KEY (plan_id, changed_on),
    CONSTRAINT fk_meal_menu_history_plan FOREIGN KEY (plan_id) REFERENCES user_meal_plans(id) ON DELETE CASCADE
);
