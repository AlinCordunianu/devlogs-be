package devlogs_api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdatePostRequest(
    @NotBlank @Size(max = 255) String title,
    @NotBlank @Size(max = 255) String slug,
    String excerpt,
    @NotBlank String content
) {}