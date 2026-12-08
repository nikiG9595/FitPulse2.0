-- Sport & Beauty Club RHEA (Бизнес парк Русе) is now Adeo Performance.
-- The old address /gyms/rhea-sport-beauty-ruse keeps working: it is redirected (301) to the new one.

-- Old gym addresses that now lead to another (renamed) gym.
CREATE TABLE gym_slug_redirects (
    old_slug VARCHAR(180) NOT NULL,
    gym_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (old_slug),
    CONSTRAINT fk_gym_slug_redirects_gym FOREIGN KEY (gym_id) REFERENCES gyms(id) ON DELETE CASCADE
);

-- Name and texts. REPLACE is a no-op where the old name does not occur.
UPDATE gyms
SET name = 'Adeo Performance',
    description = REPLACE(REPLACE(description, 'Sport & Beauty Club RHEA', 'Adeo Performance'), 'RHEA', 'Adeo Performance'),
    services = REPLACE(services, 'RHEA', 'Adeo Performance'),
    price_info = REPLACE(price_info, 'RHEA', 'Adeo Performance'),
    updated_at = NOW(6)
WHERE slug = 'rhea-sport-beauty-ruse';

-- The old photo showed the RHEA branding: remove it; the page shows the FitPulse placeholder until a new one is added.
DELETE FROM gym_photos
WHERE gym_id IN (SELECT id FROM (SELECT id FROM gyms WHERE slug = 'rhea-sport-beauty-ruse') renamed);

-- Remember the old address before the slug changes.
INSERT INTO gym_slug_redirects (old_slug, gym_id, created_at)
SELECT 'rhea-sport-beauty-ruse', id, NOW(6) FROM gyms WHERE slug = 'rhea-sport-beauty-ruse';

UPDATE gyms SET slug = 'adeo-performance-ruse' WHERE slug = 'rhea-sport-beauty-ruse';
