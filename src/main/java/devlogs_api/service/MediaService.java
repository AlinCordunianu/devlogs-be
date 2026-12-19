package devlogs_api.service;

import devlogs_api.dto.MediaResponse;
import devlogs_api.dto.PresignUploadRequest;
import devlogs_api.dto.PresignedUploadResponse;
import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;
import devlogs_api.model.User;
import devlogs_api.repository.MediaRepository;
import devlogs_api.repository.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Uploads go from the browser to the staging bucket. S3 calls are deliberately
 * made outside database transactions.
 */
@Service
public class MediaService {

    static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;
    static final long MAX_VIDEO_SIZE = 200 * 1024 * 1024;

    private static final Duration UPLOAD_URL_LIFETIME = Duration.ofMinutes(5);
    private static final Duration PREVIEW_URL_LIFETIME = Duration.ofMinutes(5);
    // A video player keeps requesting parts of the file while it plays.
    private static final Duration VIDEO_PREVIEW_URL_LIFETIME = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(MediaService.class);

    private final MediaRepository mediaRepository;
    private final UserRepository userRepository;
    private final S3Client s3Client;
    private final S3Presigner presigner;
    private final String stagingBucket;
    private final String publicBaseUrl;
    private final VideoInspector videoInspector;

    public MediaService(
            MediaRepository mediaRepository,
            UserRepository userRepository,
            S3Client s3Client,
            S3Presigner presigner,
            @Value("${r2.staging-bucket}") String stagingBucket,
            @Value("${r2.public-url}") String publicBaseUrl,
            VideoInspector videoInspector
    ) {
        this.mediaRepository = mediaRepository;
        this.userRepository = userRepository;
        this.s3Client = s3Client;
        this.presigner = presigner;
        this.stagingBucket = stagingBucket;
        this.publicBaseUrl = publicBaseUrl;
        this.videoInspector = videoInspector;
    }

    public PresignedUploadResponse createUpload(
            PresignUploadRequest request,
            Authentication authentication
    ) {
        var image = ImageType.fromContentType(request.contentType());
        var video = VideoType.fromContentType(request.contentType());

        if (image.isEmpty() && video.isEmpty()) {
            throw badRequest("Unsupported format. Use JPEG, PNG, WebP, MP4 or WebM");
        }
        if (image.isPresent()
                && (request.fileSize() <= 0 || request.fileSize() > MAX_IMAGE_SIZE)) {
            throw badRequest("Image must not be larger than 5 MB");
        }
        if (video.isPresent()
                && (request.fileSize() <= 0 || request.fileSize() > MAX_VIDEO_SIZE)) {
            throw badRequest("Video must not be larger than 200 MB");
        }

        String folder = image.isPresent() ? "images/" : "videos/";
        String extension = image.map(type -> type.extension)
                .orElseGet(() -> video.orElseThrow().extension);

        User uploader = userRepository
                .findByEmail(authentication.getName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user not found"
                ));

        // The client's filename is kept for reference only and never used in the key.
        Media media = mediaRepository.save(Media.builder()
                .objectKey(folder + UUID.randomUUID() + "." + extension)
                .originalFilename(request.filename())
                .contentType(request.contentType())
                .sizeBytes(request.fileSize())
                .uploadedBy(uploader)
                .build());

        // Signing the length and type makes R2 reject any other file.
        PutObjectRequest put = PutObjectRequest.builder()
                .bucket(stagingBucket)
                .key(media.getObjectKey())
                .contentType(media.getContentType())
                .contentLength(media.getSizeBytes())
                .build();

        var signed = presigner.presignPutObject(presign -> presign
                .signatureDuration(UPLOAD_URL_LIFETIME)
                .putObjectRequest(put));

        return new PresignedUploadResponse(
                media.getId(),
                signed.url().toString(),
                Map.of("Content-Type", media.getContentType()),
                signed.expiration()
        );
    }

    /** Verifies the uploaded file. Safe to call again after it has succeeded. */
    public MediaResponse confirmUpload(UUID id, Authentication authentication) {
        Media media = mediaRepository.findWithUploaderById(id)
                // Other users' uploads are reported as missing.
                .filter(found -> found.getUploadedBy().getEmail().equals(authentication.getName()))
                .orElseThrow(MediaService::notFound);

        if (media.getStatus() != MediaStatus.PENDING) {
            return MediaResponse.from(media, publicBaseUrl);
        }

        HeadObjectResponse object = headStagingObject(media.getObjectKey());

        // Checked before downloading, so an oversized object is never read.
        if (object.contentLength() != media.getSizeBytes()
                || !media.getContentType().equals(object.contentType())) {
            throw reject(media, "The uploaded file does not match the declared one");
        }

        var video = VideoType.fromContentType(media.getContentType());
        if (video.isPresent()) {
            verifyVideo(media, video.get(), object.eTag());
        } else {
            verifyImage(media, object.eTag());
        }

        // The ETag pins the verified bytes, so a later overwrite can be detected.
        media.setEtag(object.eTag());
        media.setStatus(MediaStatus.STAGED);

        return MediaResponse.from(mediaRepository.save(media), publicBaseUrl);
    }

    private void verifyImage(Media media, String etag) {
        ImageType type = ImageType.fromContentType(media.getContentType())
                .orElseThrow(() -> badRequest("Unsupported image format"));

        byte[] data = readObject(media.getObjectKey(), etag);

        if (!type.matches(data)) {
            throw reject(media, "The uploaded file is not a valid " + type.name() + " image");
        }

        try {
            var dimensions = ImageDecoder.decode(type, data);
            media.setWidth(dimensions.width());
            media.setHeight(dimensions.height());
        } catch (ImageDecoder.InvalidImageException e) {
            throw reject(media, e.getMessage());
        }
    }

    /** Videos are too large for memory, so they are checked from a temporary file. */
    private void verifyVideo(Media media, VideoType type, String etag) {
        Path folder = null;
        Path file = null;
        try {
            folder = Files.createTempDirectory("video-check");
            file = folder.resolve("upload." + type.extension);
            downloadObject(media.getObjectKey(), etag, file);

            byte[] header;
            try (var input = Files.newInputStream(file)) {
                header = input.readNBytes(16);
            }
            if (!type.matches(header)) {
                throw reject(media, "The uploaded file is not a valid " + type.name() + " video");
            }

            var dimensions = videoInspector.inspect(type, file);
            media.setWidth(dimensions.width());
            media.setHeight(dimensions.height());
        } catch (VideoInspector.InvalidVideoException e) {
            throw reject(media, e.getMessage());
        } catch (IOException e) {
            log.error("Could not check video {}", media.getObjectKey(), e);
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "The video could not be checked",
                    e
            );
        } finally {
            try {
                if (file != null) {
                    Files.deleteIfExists(file);
                }
                if (folder != null) {
                    Files.deleteIfExists(folder);
                }
            } catch (IOException e) {
                log.warn("Could not delete temporary video {}", file, e);
            }
        }
    }

    /** The media library: published files only, newest first. kind may be null. */
    public Page<MediaResponse> publishedMedia(String kind, int page, int size) {
        if (kind != null && !kind.equals("image") && !kind.equals("video")) {
            throw badRequest("Unknown media kind");
        }

        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by("createdAt", "id").descending()
        );
        Page<Media> found = kind == null
                ? mediaRepository.findByStatus(MediaStatus.PUBLIC, pageable)
                : mediaRepository.findByStatusAndContentTypeStartingWith(
                        MediaStatus.PUBLIC, kind + "/", pageable);
        return found
                .map(media -> MediaResponse.from(media, publicBaseUrl));
    }

    /** Where an admin can currently view the file. */
    public URI contentLocation(UUID id) {
        Media media = mediaRepository.findById(id)
                .filter(found -> found.getStatus() != MediaStatus.PENDING)
                .orElseThrow(MediaService::notFound);

        if (media.getStatus() == MediaStatus.PUBLIC) {
            return URI.create(publicBaseUrl + "/" + media.getObjectKey());
        }

        var signed = presigner.presignGetObject(presign -> presign
                .signatureDuration(media.getContentType().startsWith("video/")
                        ? VIDEO_PREVIEW_URL_LIFETIME
                        : PREVIEW_URL_LIFETIME)
                .getObjectRequest(get -> get
                        .bucket(stagingBucket)
                        .key(media.getObjectKey())));

        return URI.create(signed.url().toString());
    }

    private HeadObjectResponse headStagingObject(String key) {
        try {
            return s3Client.headObject(head -> head.bucket(stagingBucket).key(key));
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Uploaded file not found"
                );
            }
            throw storageFailure(e);
        } catch (SdkException e) {
            throw storageFailure(e);
        }
    }

    private void downloadObject(String key, String etag, Path target) {
        GetObjectRequest request = GetObjectRequest.builder()
                .bucket(stagingBucket)
                .key(key)
                .ifMatch(etag)
                .build();
        try {
            s3Client.getObject(request, ResponseTransformer.toFile(target));
        } catch (S3Exception e) {
            if (e.statusCode() == 412) {
                throw changedWhileVerifying();
            }
            throw storageFailure(e);
        } catch (SdkException e) {
            throw storageFailure(e);
        }
    }

    private static ResponseStatusException changedWhileVerifying() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "The file changed while being verified. Confirm again"
        );
    }

    private byte[] readObject(String key, String etag) {
        GetObjectRequest request = GetObjectRequest.builder()
                .bucket(stagingBucket)
                .key(key)
                .ifMatch(etag)
                .build();
        try {
            return s3Client.getObjectAsBytes(request).asByteArray();
        } catch (S3Exception e) {
            if (e.statusCode() == 412) {
                throw changedWhileVerifying();
            }
            throw storageFailure(e);
        } catch (SdkException e) {
            throw storageFailure(e);
        }
    }

    /** Removes an invalid upload and returns the error to throw. */
    private ResponseStatusException reject(Media media, String reason) {
        discard(media);
        return badRequest(reason);
    }

    private void discard(Media media) {
        try {
            s3Client.deleteObject(delete -> delete
                    .bucket(stagingBucket)
                    .key(media.getObjectKey()));
        } catch (SdkException e) {
            // Keep the PENDING row so that the cleanup job can retry.
            log.warn("Could not delete rejected upload {}", media.getObjectKey(), e);
            return;
        }
        mediaRepository.delete(media);
    }

    private static ResponseStatusException storageFailure(SdkException cause) {
        log.error("Media storage request failed", cause);
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Media storage is unavailable",
                cause
        );
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Media not found");
    }
}
