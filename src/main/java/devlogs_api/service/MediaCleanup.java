package devlogs_api.service;

import devlogs_api.model.Media;
import devlogs_api.repository.MediaRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Removes abandoned uploads. It only touches files recorded in this database,
 * because another environment may share the staging bucket.
 */
@Component
public class MediaCleanup {

    static final Duration PENDING_LIFETIME = Duration.ofHours(24);
    static final Duration UNUSED_LIFETIME = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(MediaCleanup.class);

    private final MediaRepository mediaRepository;
    private final S3Client s3Client;
    private final String stagingBucket;

    public MediaCleanup(
            MediaRepository mediaRepository,
            S3Client s3Client,
            @Value("${r2.staging-bucket}") String stagingBucket
    ) {
        this.mediaRepository = mediaRepository;
        this.s3Client = s3Client;
        this.stagingBucket = stagingBucket;
    }

    @Scheduled(
            initialDelayString = "${media.cleanup.interval:PT1H}",
            fixedDelayString = "${media.cleanup.interval:PT1H}"
    )
    public void removeAbandonedUploads() {
        OffsetDateTime now = OffsetDateTime.now();

        for (Media media : mediaRepository.findAbandoned(
                now.minus(PENDING_LIFETIME), now.minus(UNUSED_LIFETIME))) {
            try {
                // The file goes first, so a failure leaves the row for the next run.
                s3Client.deleteObject(delete -> delete
                        .bucket(stagingBucket)
                        .key(media.getObjectKey()));
                mediaRepository.delete(media);
                log.info("Removed abandoned upload {}", media.getObjectKey());
            } catch (SdkException e) {
                log.warn("Could not remove abandoned upload {}", media.getObjectKey(), e);
            }
        }
    }
}
