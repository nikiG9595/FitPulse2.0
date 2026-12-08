-- Photos of Adeo Performance (formerly RHEA), provided by the gym and used with permission (see images/gyms/ATTRIBUTIONS.md).
-- 01 becomes the cover unless an administrator already chose one; existing photos are never duplicated.
INSERT INTO gym_photos (gym_id, image_url, alt_text, sort_order, cover_photo)
SELECT gym.id, source.image_url, gym.name, source.sort_order,
       source.sort_order = 0 AND NOT EXISTS (
           SELECT 1 FROM gym_photos existing_cover
           WHERE existing_cover.gym_id = gym.id AND existing_cover.cover_photo = TRUE
       )
FROM (
    SELECT 'adeo-performance-ruse' AS gym_slug, '/images/gyms/adeo-performance-ruse-01.webp' AS image_url, 0 AS sort_order
    UNION ALL
    SELECT 'adeo-performance-ruse', '/images/gyms/adeo-performance-ruse-02.webp', 1
) source
JOIN gyms gym ON gym.slug = source.gym_slug
WHERE NOT EXISTS (
    SELECT 1 FROM gym_photos photo
    WHERE photo.gym_id = gym.id AND photo.image_url = source.image_url
);
