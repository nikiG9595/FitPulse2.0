ALTER TABLE user_meal_plans ADD COLUMN original_weekly_menu LONGTEXT;
ALTER TABLE user_meal_plans ADD COLUMN diet_style VARCHAR(20);

UPDATE user_meal_plans p
SET diet_style = (
    SELECT CASE
        WHEN t.demo_code = 'vegan' OR LOWER(t.name) LIKE '%веган%' OR LOWER(t.name) LIKE '%vegan%' THEN 'vegan'
        WHEN t.demo_code = 'vegetarian' OR LOWER(t.name) LIKE '%вегетари%' OR LOWER(t.name) LIKE '%vegetarian%' THEN 'vegetarian'
        WHEN t.demo_code = 'low-carb' OR LOWER(t.name) LIKE '%нисковъглехидрат%' OR LOWER(t.name) LIKE '%low-carb%' THEN 'low-carb'
        ELSE 'standard'
    END
    FROM meal_plan_templates t WHERE t.id = p.source_template_id
)
WHERE p.source_template_id IS NOT NULL;

CREATE TABLE personal_meal_overrides (
    plan_id BIGINT NOT NULL,
    meal_date DATE NOT NULL,
    meal_index INT NOT NULL,
    meal_json LONGTEXT NOT NULL,
    PRIMARY KEY (plan_id, meal_date, meal_index),
    CONSTRAINT fk_personal_meal_overrides_plan FOREIGN KEY (plan_id) REFERENCES user_meal_plans(id) ON DELETE CASCADE
);

