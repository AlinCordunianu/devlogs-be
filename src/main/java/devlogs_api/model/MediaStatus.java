package devlogs_api.model;

public enum MediaStatus {
    /** Upload URL issued, file not verified yet. */
    PENDING,
    /** Verified and stored in the staging bucket. */
    STAGED,
    /** Copied to the public bucket. */
    PUBLIC
}
