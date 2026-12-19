CREATE TABLE media (
    id UUID PRIMARY KEY,

    object_key VARCHAR(255) NOT NULL UNIQUE,
    original_filename VARCHAR(255) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL,
    etag VARCHAR(100),

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    uploaded_by BIGINT NOT NULL,

    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT media_status_check
        CHECK (status IN ('PENDING', 'STAGED', 'PUBLIC')),

    CONSTRAINT media_size_check
        CHECK (size_bytes > 0),

    CONSTRAINT fk_media_uploaded_by
        FOREIGN KEY (uploaded_by)
            REFERENCES users(id)
);

-- Used by the cleanup of abandoned uploads.
CREATE INDEX idx_media_status_created_at ON media (status, created_at);
