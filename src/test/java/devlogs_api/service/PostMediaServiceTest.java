package devlogs_api.service;

import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;
import devlogs_api.repository.MediaRepository;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PostMediaServiceTest {

    private final MediaRepository repository = mock(MediaRepository.class);
    private final S3Client s3 = mock(S3Client.class);
    private final PostMediaService service = new PostMediaService(
            repository, s3, "staging", "public", "https://media.example.test");

    @Test
    void findsMediaByIdAndByPublicUrl() {
        Media byId = staged();
        Media byUrl = staged();
        when(repository.findAllById(any())).thenReturn(List.of(byId));
        when(repository.findByObjectKeyIn(any())).thenReturn(List.of(byUrl));

        var references = service.resolve("<img data-media-id=\"" + byId.getId() + "\">"
                + "<img src=\"https://media.example.test/" + byUrl.getObjectKey() + "\">");

        assertTrue(references.complete());
        assertEquals(List.of(byId, byUrl), references.media());
    }

    @Test
    void refusesToPublishUnknownOrUnfinishedMedia() {
        String content = "<img data-media-id=\"" + UUID.randomUUID() + "\">";
        when(repository.findAllById(any())).thenReturn(List.of());
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.requireAll(content));

        Media pending = staged();
        pending.setStatus(MediaStatus.PENDING);
        when(repository.findAllById(any())).thenReturn(List.of(pending));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.requireAll(content));
    }

    @Test
    void copiesTheVerifiedBytesThenRemovesTheStagingFile() {
        Media media = staged();
        copyReturns("\"etag\"");

        service.publish(List.of(media));

        verify(s3).copyObject(argThat((CopyObjectRequest copy) ->
                copy.sourceBucket().equals("staging")
                        && copy.destinationBucket().equals("public")
                        && copy.copySourceIfMatch().equals("\"etag\"")));
        assertEquals(MediaStatus.PUBLIC, media.getStatus());
        verify(repository).save(media);
        verify(s3, times(1)).deleteObject(any(Consumer.class));
    }

    @Test
    void keepsTheMediaStagedWhenTheCopyFails() {
        Media media = staged();
        when(s3.copyObject(any(CopyObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(412).build())
                .thenThrow(S3Exception.builder().statusCode(500).build());

        assertStatus(HttpStatus.CONFLICT, () -> service.publish(List.of(media)));
        assertStatus(HttpStatus.BAD_GATEWAY, () -> service.publish(List.of(media)));

        assertEquals(MediaStatus.STAGED, media.getStatus());
        verify(s3, never()).deleteObject(any(Consumer.class));
    }

    @Test
    void removesACopyThatDiffersFromTheVerifiedFile() {
        Media media = staged();
        copyReturns("\"other\"");

        assertStatus(HttpStatus.CONFLICT, () -> service.publish(List.of(media)));

        assertEquals(MediaStatus.STAGED, media.getStatus());
        verify(s3).deleteObject(any(Consumer.class));
        verify(repository, never()).save(any());
    }

    @Test
    void finishesAPublishThatWasAlreadyCopied() {
        Media media = staged();
        when(s3.copyObject(any(CopyObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());
        when(s3.headObject(any(Consumer.class)))
                .thenReturn(HeadObjectResponse.builder().eTag("\"etag\"").build());

        service.publish(List.of(media));

        assertEquals(MediaStatus.PUBLIC, media.getStatus());
    }

    @Test
    void cleanupKeepsTheRowWhenTheFileCannotBeDeleted() {
        Media media = staged();
        when(repository.findAbandoned(any(), any())).thenReturn(List.of(media));
        when(s3.deleteObject(any(Consumer.class)))
                .thenThrow(S3Exception.builder().statusCode(500).build())
                .thenReturn(DeleteObjectResponse.builder().build());
        MediaCleanup cleanup = new MediaCleanup(repository, s3, "staging");

        cleanup.removeAbandonedUploads();
        verify(repository, never()).delete(any());

        cleanup.removeAbandonedUploads();
        verify(repository).delete(media);
    }

    private void copyReturns(String etag) {
        when(s3.copyObject(any(CopyObjectRequest.class))).thenReturn(CopyObjectResponse.builder()
                .copyObjectResult(CopyObjectResult.builder().eTag(etag).build())
                .build());
    }

    private static Media staged() {
        UUID id = UUID.randomUUID();
        return Media.builder()
                .id(id)
                .objectKey("images/" + id + ".png")
                .originalFilename("a.png")
                .contentType("image/png")
                .etag("\"etag\"")
                .status(MediaStatus.STAGED)
                .build();
    }

    private static void assertStatus(HttpStatus expected, Runnable call) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, call::run).getStatusCode());
    }
}
