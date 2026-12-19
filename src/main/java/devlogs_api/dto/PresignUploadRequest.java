package devlogs_api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PresignUploadRequest(
        @NotBlank @Size(max = 255) String filename,
        @NotBlank String contentType,
        @Min(1) long fileSize
) {}
