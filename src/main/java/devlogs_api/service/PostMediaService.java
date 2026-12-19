package devlogs_api.service;

import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;
import devlogs_api.repository.MediaRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.MetadataDirective;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Tracks which files a post uses and copies them to the public bucket. S3 calls
 * are deliberately made outside database transactions.
 */
@Service
public class PostMediaService {

    private static final String UUID_PATTERN =
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private static final Pattern MEDIA_ID =
            Pattern.compile("data-media-id\\s*=\\s*[\"'](" + UUID_PATTERN + ")[\"']");

    // Keys are unique per upload, so a public file never changes.
    private static final String PUBLIC_CACHE_CONTROL = "public, max-age=31536000, immutable";

    private static final Logger log = LoggerFactory.getLogger(PostMediaService.class);

    private final MediaRepository mediaRepository;
    private final S3Client s3Client;
    private final String stagingBucket;
    private final String publicBucket;
    private final Pattern publicUrl;

    public PostMediaService(
            MediaRepository mediaRepository,
            S3Client s3Client,
            @Value("${r2.staging-bucket}") String stagingBucket,
            @Value("${r2.bucket}") String publicBucket,
            @Value("${r2.public-url}") String publicBaseUrl
    ) {
        this.mediaRepository = mediaRepository;
        this.s3Client = s3Client;
        this.stagingBucket = stagingBucket;
        this.publicBucket = publicBucket;
        this.publicUrl = Pattern.compile(Pattern.quote(publicBaseUrl + "/")
                + "((?:images|videos)/" + UUID_PATTERN + "\\.[a-z0-9]+)");
    }

    /** complete is false when the content points at a file that is not known. */
    public record References(List<Media> media, boolean complete) {}

    public References resolve(String content) {
        Set<UUID> ids = new LinkedHashSet<>();
        var idMatcher = MEDIA_ID.matcher(content);
        while (idMatcher.find()) {
            ids.add(UUID.fromString(idMatcher.group(1)));
        }

        Set<String> keys = new LinkedHashSet<>();
        var urlMatcher = publicUrl.matcher(content);
        while (urlMatcher.find()) {
            keys.add(urlMatcher.group(1));
        }

        List<Media> byId = ids.isEmpty() ? List.of() : mediaRepository.findAllById(ids);
        List<Media> byKey = keys.isEmpty() ? List.of() : mediaRepository.findByObjectKeyIn(keys);

        List<Media> media = new ArrayList<>(byId);
        byKey.stream()
                .filter(found -> media.stream().noneMatch(item -> item.getId().equals(found.getId())))
                .forEach(media::add);

        return new References(media, byId.size() == ids.size() && byKey.size() == keys.size());
    }

    /** The files used by content that is about to become public. */
    public List<Media> requireAll(String content) {
        References references = resolve(content);

        if (!references.complete()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The article uses a file that no longer exists. Remove it and add it again"
            );
        }
        if (references.media().stream().anyMatch(item -> item.getStatus() == MediaStatus.PENDING)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The article uses a file whose upload did not finish. Remove it and add it again"
            );
        }
        return references.media();
    }

    /** Must be called inside a transaction. */
    public void link(Long postId, List<Media> media) {
        mediaRepository.unlinkPost(postId);
        media.forEach(item -> mediaRepository.linkToPost(postId, item.getId()));
    }

    /** Makes every file public. Safe to repeat after a partial failure. */
    public void publish(List<Media> media) {
        media.stream()
                .filter(item -> item.getStatus() == MediaStatus.STAGED)
                .forEach(this::publishOne);
    }

    private void publishOne(Media media) {
        String key = media.getObjectKey();
        CopyObjectRequest copy = CopyObjectRequest.builder()
                .sourceBucket(stagingBucket)
                .sourceKey(key)
                .destinationBucket(publicBucket)
                .destinationKey(key)
                // Only the bytes that passed verification may be copied.
                .copySourceIfMatch(media.getEtag())
                .metadataDirective(MetadataDirective.REPLACE)
                .contentType(media.getContentType())
                .cacheControl(PUBLIC_CACHE_CONTROL)
                .build();

        try {
            String copied = s3Client.copyObject(copy).copyObjectResult().eTag();

            // Also checked here, in case the storage ignores the condition.
            if (!sameEtag(media.getEtag(), copied)) {
                s3Client.deleteObject(delete -> delete.bucket(publicBucket).key(key));
                throw conflict(media, "did not match the verified file after copying");
            }
        } catch (S3Exception e) {
            if (e.statusCode() == 412) {
                throw conflict(media, "changed after it was verified");
            }
            if (e.statusCode() != 404) {
                throw storageFailure(e);
            }
            // An earlier or parallel attempt may already have moved the file.
            if (!isPublic(media)) {
                throw conflict(media, "is missing from storage");
            }
        } catch (SdkException e) {
            throw storageFailure(e);
        }

        media.setStatus(MediaStatus.PUBLIC);
        mediaRepository.save(media);

        try {
            s3Client.deleteObject(delete -> delete.bucket(stagingBucket).key(key));
        } catch (SdkException e) {
            log.warn("Could not delete published file {} from staging", key, e);
        }
    }

    private boolean isPublic(Media media) {
        try {
            var object = s3Client.headObject(head -> head.bucket(publicBucket).key(media.getObjectKey()));
            return sameEtag(media.getEtag(), object.eTag());
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw storageFailure(e);
        } catch (SdkException e) {
            throw storageFailure(e);
        }
    }

    private static boolean sameEtag(String first, String second) {
        return first != null && second != null
                && first.replace("\"", "").equals(second.replace("\"", ""));
    }

    private static ResponseStatusException conflict(Media media, String problem) {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                (media.getContentType().startsWith("video/") ? "The video" : "The image")
                        + " \"" + media.getOriginalFilename() + "\" " + problem
                        + ". Remove it and upload it again"
        );
    }

    private static ResponseStatusException storageFailure(SdkException cause) {
        log.error("Publishing media failed", cause);
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Media storage is unavailable. The article was not saved",
                cause
        );
    }
}
