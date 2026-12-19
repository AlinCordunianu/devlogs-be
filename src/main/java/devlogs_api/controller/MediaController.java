package devlogs_api.controller;

import devlogs_api.dto.MediaResponse;
import devlogs_api.dto.PresignUploadRequest;
import devlogs_api.dto.PresignedUploadResponse;
import devlogs_api.service.MediaService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.web.PagedModel;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/admin/media")
@RequiredArgsConstructor
public class MediaController {

    private final MediaService mediaService;

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER', 'VIEWER')")
    public PagedModel<MediaResponse> published(
            @RequestParam(required = false) String kind,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size
    ) {
        return new PagedModel<>(mediaService.publishedMedia(
                kind,
                Math.max(0, page),
                Math.clamp(size, 1, 48)
        ));
    }

    @PostMapping("/presign")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER')")
    @ResponseStatus(HttpStatus.CREATED)
    public PresignedUploadResponse presign(
            @Valid @RequestBody PresignUploadRequest request,
            Authentication authentication
    ) {
        return mediaService.createUpload(request, authentication);
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER')")
    public MediaResponse confirm(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        return mediaService.confirmUpload(id, authentication);
    }

    @GetMapping("/{id}/content")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER', 'VIEWER')")
    public ResponseEntity<Void> content(@PathVariable UUID id) {
        return ResponseEntity
                .status(HttpStatus.FOUND)
                .location(mediaService.contentLocation(id))
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
