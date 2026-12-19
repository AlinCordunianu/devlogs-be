CREATE TABLE post_media (
    post_id  BIGINT NOT NULL REFERENCES posts (id) ON DELETE CASCADE,
    media_id UUID   NOT NULL REFERENCES media (id),
    PRIMARY KEY (post_id, media_id)
);

CREATE INDEX post_media_media_id_idx ON post_media (media_id);

-- Link posts saved before this table existed, so the cleanup job keeps their images.
INSERT INTO post_media (post_id, media_id)
SELECT p.id, m.id
FROM posts p
JOIN media m ON position(m.id::text IN p.content) > 0;
