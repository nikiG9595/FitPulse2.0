-- Food eaten outside the meal plan ("+ Добави извън режима"). Values are totals for the eaten amount.
-- source_ref: extra:<code> (content/extra-foods.json), usda:<NDB number> (food_catalog), off:<barcode> (Open Food Facts) or manual.
CREATE TABLE off_plan_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BINARY(16) NOT NULL,
    entry_date DATE NOT NULL,
    entry_time TIME NOT NULL,
    name VARCHAR(150) NOT NULL,
    grams DOUBLE NOT NULL,
    calories DOUBLE NOT NULL,
    protein DOUBLE NOT NULL,
    carbs DOUBLE NOT NULL,
    fat DOUBLE NOT NULL,
    source VARCHAR(120) NOT NULL,
    source_ref VARCHAR(80) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_off_plan_entries_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE INDEX idx_off_plan_entries_user_date ON off_plan_entries (user_id, entry_date);
