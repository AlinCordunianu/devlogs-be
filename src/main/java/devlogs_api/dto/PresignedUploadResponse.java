package devlogs_api.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** The client must PUT the file to uploadUrl with exactly these headers. */
public record PresignedUploadResponse(
        UUID id,
        String uploadUrl,
        Map<String, String> headers,
        Instant expiresAt
) {}
