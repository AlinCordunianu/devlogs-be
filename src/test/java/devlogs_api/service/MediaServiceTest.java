package devlogs_api.service;

import devlogs_api.dto.PresignUploadRequest;
import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;
import devlogs_api.model.User;
import devlogs_api.repository.MediaRepository;
import devlogs_api.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MediaServiceTest {

    private static final byte[] PNG = ImageDecoderTest.encode("png", 3, 2);

    private final MediaRepository mediaRepository = mock(MediaRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final S3Client s3 = mock(S3Client.class);
    private final VideoInspector videoInspector = mock(VideoInspector.class);
    private final Authentication author = new TestingAuthenticationToken("author@example.test", "x");
    private final User user = User.builder().email("author@example.test").build();
    private MediaService service;

    @BeforeEach
    void setUp() {
        S3Presigner presigner = S3Presigner.builder()
                .endpointOverride(URI.create("https://account.r2.example.test"))
                .region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("test-key", "test-secret")))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
        service = new MediaService(mediaRepository, userRepository, s3, presigner,
                "staging", "https://media.example.test", videoInspector);
        when(userRepository.findByEmail("author@example.test")).thenReturn(Optional.of(user));
        when(mediaRepository.save(any())).thenAnswer(call -> {
            Media media = call.getArgument(0);
            if (media.getId() == null) {
                media.setId(UUID.randomUUID());
            }
            return media;
        });
    }

    @Test
    void presignsIntoStagingWithSignedTypeAndLength() {
        var response = service.createUpload(new PresignUploadRequest("a.png", "image/png", 1234), author);

        URI url = URI.create(response.uploadUrl());
        assertTrue(url.getPath().matches("/staging/images/[a-f0-9-]{36}\\.png"), url.getPath());
        assertTrue(url.getQuery().contains("X-Amz-SignedHeaders=content-length;content-type;host"), url.getQuery());
        assertFalse(url.getQuery().toLowerCase().contains("checksum"), url.getQuery());
    }

    @Test
    void rejectsUnsupportedTypeAndOversizedFile() {
        assertStatus(HttpStatus.BAD_REQUEST, () ->
                service.createUpload(new PresignUploadRequest("a.svg", "image/svg+xml", 10), author));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.createUpload(
                new PresignUploadRequest("a.png", "image/png", MediaService.MAX_IMAGE_SIZE + 1), author));
        verify(mediaRepository, never()).save(any());
    }

    @Test
    void confirmStagesAValidImage() {
        Media media = pending();
        stored(PNG.length, "image/png", PNG);

        var response = service.confirmUpload(media.getId(), author);

        assertEquals(MediaStatus.STAGED, response.status());
        assertEquals("\"etag\"", media.getEtag());
        assertEquals(3, response.width());
        assertEquals(2, response.height());
        assertEquals("https://media.example.test/images/test.png", response.url());
    }

    @Test
    void confirmDeletesContentThatIsNotTheDeclaredImage() {
        Media media = pending();
        stored(PNG.length, "image/png", "<html></html".getBytes());

        assertStatus(HttpStatus.BAD_REQUEST, () -> service.confirmUpload(media.getId(), author));

        verify(s3).deleteObject(any(Consumer.class));
        verify(mediaRepository).delete(media);
    }

    @Test
    void confirmDeletesATruncatedImage() {
        Media media = pending();
        byte[] truncated = Arrays.copyOf(PNG, PNG.length / 2);
        media.setSizeBytes(truncated.length);
        stored(truncated.length, "image/png", truncated);

        assertStatus(HttpStatus.BAD_REQUEST, () -> service.confirmUpload(media.getId(), author));

        verify(mediaRepository).delete(media);
    }

    @Test
    void confirmReportsAMissingFileAndAStorageFailure() {
        Media media = pending();
        when(s3.headObject(any(Consumer.class)))
                .thenThrow(NoSuchKeyException.builder().statusCode(404).build())
                .thenThrow(S3Exception.builder().statusCode(500).build());

        assertStatus(HttpStatus.NOT_FOUND, () -> service.confirmUpload(media.getId(), author));
        assertStatus(HttpStatus.BAD_GATEWAY, () -> service.confirmUpload(media.getId(), author));
        verify(mediaRepository, never()).delete(any());
    }

    @Test
    void confirmHidesOtherUsersUploads() {
        Media media = pending();
        var other = new TestingAuthenticationToken("other@example.test", "x");

        assertStatus(HttpStatus.NOT_FOUND, () -> service.confirmUpload(media.getId(), other));
        verifyNoInteractions(s3);
    }

    @Test
    void previewSignsStagedFilesAndUsesThePublicUrlOncePublished() {
        Media media = pending();
        when(mediaRepository.findById(media.getId())).thenReturn(Optional.of(media));

        assertStatus(HttpStatus.NOT_FOUND, () -> service.contentLocation(media.getId()));
        media.setStatus(MediaStatus.STAGED);
        assertTrue(service.contentLocation(media.getId()).toString().contains("X-Amz-Signature"));
        media.setStatus(MediaStatus.PUBLIC);
        assertEquals(URI.create("https://media.example.test/images/test.png"),
                service.contentLocation(media.getId()));
    }

    @Test
    void theLibraryListsOnlyPublishedMediaNewestFirst() {
        Media media = pending();
        media.setStatus(MediaStatus.PUBLIC);
        var pageable = PageRequest.of(1, 12, Sort.by("createdAt", "id").descending());
        when(mediaRepository.findByStatus(MediaStatus.PUBLIC, pageable))
                .thenReturn(new PageImpl<>(List.of(media), pageable, 13));

        var page = service.publishedMedia(null, 1, 12);

        assertEquals(13, page.getTotalElements());
        assertEquals(media.getId(), page.getContent().getFirst().id());
    }

    @Test
    void presignsVideosIntoTheirOwnFolderWithALargerLimit() {
        var response = service.createUpload(new PresignUploadRequest(
                "a.mp4", "video/mp4", MediaService.MAX_VIDEO_SIZE), author);

        assertTrue(URI.create(response.uploadUrl()).getPath()
                .matches("/staging/videos/[a-f0-9-]{36}\\.mp4"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.createUpload(new PresignUploadRequest(
                "a.mp4", "video/mp4", MediaService.MAX_VIDEO_SIZE + 1), author));
    }

    private Media pending() {
        Media media = Media.builder()
                .id(UUID.randomUUID())
                .objectKey("images/test.png")
                .contentType("image/png")
                .sizeBytes(PNG.length)
                .uploadedBy(user)
                .build();
        when(mediaRepository.findWithUploaderById(media.getId())).thenReturn(Optional.of(media));
        return media;
    }

    private void stored(long size, String contentType, byte[] content) {
        when(s3.headObject(any(Consumer.class))).thenReturn(HeadObjectResponse.builder()
                .contentLength(size).contentType(contentType).eTag("\"etag\"").build());
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(
                ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), content));
    }

    private static void assertStatus(HttpStatus expected, Runnable call) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, call::run).getStatusCode());
    }
}
