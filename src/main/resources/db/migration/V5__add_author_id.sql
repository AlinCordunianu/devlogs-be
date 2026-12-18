ALTER TABLE posts
    ADD COLUMN author_id BIGINT;

ALTER TABLE posts
    ADD CONSTRAINT fk_posts_author
        FOREIGN KEY (author_id)
            REFERENCES users(id);