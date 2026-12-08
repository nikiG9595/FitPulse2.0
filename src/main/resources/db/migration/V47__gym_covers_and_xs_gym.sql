-- New gym covers, provided by the gyms and used with permission (see images/gyms/ATTRIBUTIONS.md), and the new XS Gym in Ruse.

-- XS Gym, ul. Nikolaevska 12, Ruse. Website, services and prices are left empty on purpose.
-- The coordinates are approximate: OpenStreetMap has the street but not house number 12.
INSERT INTO gyms (city_id, name, slug, description, address, latitude, longitude, phone, website_url,
                  opening_hours, services, price_info, status, created_at, updated_at)
SELECT city.id, 'XS Gym', 'xs-gym-ruse', 'Фитнес в центъра на Русе.', 'ул. „Николаевска“ 12, Център',
       43.843000, 25.947800, '+359 886 708 507', NULL,
       'Всеки ден 06:30–23:00', NULL, NULL, 'PUBLISHED', NOW(6), NOW(6)
FROM cities city
WHERE city.slug = 'ruse'
  AND NOT EXISTS (SELECT 1 FROM gyms existing WHERE existing.slug = 'xs-gym-ruse');

-- Adeo Performance: the new photo becomes the cover. The two earlier photos stay in the gallery after it.
UPDATE gym_photos
SET cover_photo = FALSE, sort_order = sort_order + 1
WHERE gym_id IN (SELECT id FROM (SELECT id FROM gyms WHERE slug = 'adeo-performance-ruse') adeo)
  AND image_url <> '/images/gyms/adeo-performance-ruse-03.webp';

-- Covers for Adeo Performance, Max Gym, Fitness Olimpia and XS Gym. Existing photos are never duplicated.
INSERT INTO gym_photos (gym_id, image_url, alt_text, sort_order, cover_photo)
SELECT gym.id, source.image_url, gym.name, 0, NOT EXISTS (
           SELECT 1 FROM gym_photos existing_cover
           WHERE existing_cover.gym_id = gym.id AND existing_cover.cover_photo = TRUE
       )
FROM (
    SELECT 'adeo-performance-ruse' AS gym_slug, '/images/gyms/adeo-performance-ruse-03.webp' AS image_url
    UNION ALL
    SELECT 'max-gym-ruse', '/images/gyms/max-gym-ruse-01.webp'
    UNION ALL
    SELECT 'fitness-olimpia-ruse', '/images/gyms/fitness-olimpia-ruse-01.webp'
    UNION ALL
    SELECT 'xs-gym-ruse', '/images/gyms/xs-gym-ruse-01.webp'
) source
JOIN gyms gym ON gym.slug = source.gym_slug
WHERE NOT EXISTS (
    SELECT 1 FROM gym_photos photo
    WHERE photo.gym_id = gym.id AND photo.image_url = source.image_url
);
