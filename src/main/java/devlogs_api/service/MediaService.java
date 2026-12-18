
package devlogs_api.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@Service
public class MediaService {

    private static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;

    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "image/jpeg", "jpg",
            "image/png", "png",
            "image/webp", "webp"
    );

    private final S3Presigner presigner;
    private final String bucket;

    private final S3Client s3Client;

    public MediaService(
            S3Presigner presigner,
            S3Client s3Client,
            @Value("${r2.bucket}") String bucket
    ) {
        this.presigner = presigner;
        this.bucket = bucket;
        this.s3Client = s3Client;

    }

    public PresignedUpload createUpload(
            String contentType,
            long fileSize
    ) {
        String extension = IMAGE_TYPES.get(contentType);

        if (extension == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported image format"
            );
        }

        if (fileSize <= 0 || fileSize > MAX_IMAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Image must be smaller than 5 MB"
            );
        }

        String key = "images/" + UUID.randomUUID() + "." + extension;

        PutObjectRequest putObjectRequest =
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .build();

        PutObjectPresignRequest presignRequest =
                PutObjectPresignRequest.builder()
                        .signatureDuration(Duration.ofMinutes(5))
                        .putObjectRequest(putObjectRequest)
                        .build();

        var signedRequest = presigner.presignPutObject(
                presignRequest
        );

        return new PresignedUpload(
                signedRequest.url().toString(),
                key
        );
    }

    public record PresignedUpload(
            String uploadUrl,
            String key
    ) {}

    public ConfirmedUpload confirmUpload(String key) {
        if (key == null ||
                !key.matches("images/[a-f0-9-]{36}\\.(png|jpg|webp)")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid media key"
            );
        }

        HeadObjectResponse object;

        try {
            object = s3Client.headObject(
                    HeadObjectRequest.builder()
                            .bucket(bucket)
                            .key(key)
                            .build()
            );
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Uploaded file not found"
                );
            }
            throw e;
        }

        long size = object.contentLength();
        String contentType = object.contentType();

        if (size <= 0 || size > MAX_IMAGE_SIZE ||
                !IMAGE_TYPES.containsKey(contentType)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid uploaded image"
            );
        }

        String expectedExtension = IMAGE_TYPES.get(contentType);

        if (!key.endsWith("." + expectedExtension)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Image type does not match extension"
            );
        }

        return new ConfirmedUpload(
                "https://media.alincordunianu.ro/" + key,
                key,
                contentType,
                size
        );
    }

    public record ConfirmedUpload(
            String url,
            String key,
            String contentType,
            long fileSize
    ) {}
}
