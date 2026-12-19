package devlogs_api.dto;

import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;

import java.util.UUID;

/**
 * url is the address to store in article content; it only resolves once the
 * media is public. Until then, display previewPath (relative to the API).
 */
public record MediaResponse(
        UUID id,
        String url,
        String previewPath,
        String originalFilename,
        String contentType,
        long fileSize,
        Integer width,
        Integer height,
        MediaStatus status
) {
    public static MediaResponse from(Media media, String publicBaseUrl) {
        return new MediaResponse(
                media.getId(),
                publicBaseUrl + "/" + media.getObjectKey(),
                "/api/admin/media/" + media.getId() + "/content",
                media.getOriginalFilename(),
                media.getContentType(),
                media.getSizeBytes(),
                media.getWidth(),
                media.getHeight(),
                media.getStatus()
        );
    }
}
