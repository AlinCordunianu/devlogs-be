
package devlogs_api.controller;

import devlogs_api.service.MediaService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/media")
@RequiredArgsConstructor
public class MediaController {

    private final MediaService mediaService;

    public record PresignRequest(
            @NotBlank String contentType,
            @Min(1) long fileSize
    ) {}

    @PostMapping("/presign")
    @PreAuthorize(
            "hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER')"
    )
    public MediaService.PresignedUpload presign(
            @Valid @RequestBody PresignRequest request
    ) {
        return mediaService.createUpload(
                request.contentType(),
                request.fileSize()
        );
    }
    public record ConfirmUploadRequest(
            @NotBlank String key
    ) {}

    @PostMapping("/confirm")
    @PreAuthorize(
            "hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER')"
    )
    public MediaService.ConfirmedUpload confirm(
            @Valid @RequestBody ConfirmUploadRequest request
    ) {
        return mediaService.confirmUpload(request.key());
    }
}
