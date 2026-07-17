USE little_blue_note;

-- Idempotent demo interactions for fresh databases and existing course-demo data.
-- The normalized tables store (post_id, user_id); author_id is joined from lbn_post.
INSERT IGNORE INTO lbn_like (post_id, user_id, created_at)
SELECT post_id, user_id, DATE_SUB(CURRENT_TIMESTAMP, INTERVAL rank_no DAY)
FROM (
  SELECT p.id AS post_id, u.id AS user_id,
         ROW_NUMBER() OVER (
           PARTITION BY u.id
           ORDER BY
             CASE WHEN CONCAT('|', u.interests, '|') LIKE CONCAT('%|', p.field, '|%') THEN 0 ELSE 1 END,
             MOD(p.id * 31 + u.id * 17, 997), p.id
         ) AS rank_no
  FROM lbn_user u
  JOIN lbn_post p ON p.author_id <> u.id
) ranked
WHERE rank_no <= 6;

INSERT IGNORE INTO lbn_favorite (post_id, user_id, created_at)
SELECT post_id, user_id, DATE_SUB(CURRENT_TIMESTAMP, INTERVAL rank_no HOUR)
FROM (
  SELECT p.id AS post_id, u.id AS user_id,
         ROW_NUMBER() OVER (
           PARTITION BY u.id
           ORDER BY
             CASE WHEN CONCAT('|', u.interests, '|') LIKE CONCAT('%|', p.field, '|%') THEN 0 ELSE 1 END,
             MOD(p.id * 43 + u.id * 23, 991), p.id
         ) AS rank_no
  FROM lbn_user u
  JOIN lbn_post p ON p.author_id <> u.id
) ranked
WHERE rank_no <= 3;

-- Repair denormalized counters from the relationship tables.
UPDATE lbn_post p
SET like_count = (SELECT COUNT(*) FROM lbn_like l WHERE l.post_id = p.id),
    favorite_count = (SELECT COUNT(*) FROM lbn_favorite f WHERE f.post_id = p.id);
