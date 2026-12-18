
package devlogs_api.dto;

import devlogs_api.model.Post;

import java.time.OffsetDateTime;

public record PostResponse(
        Long id,
        String title,
        String slug,
        String excerpt,
        String content,
        String status,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        OffsetDateTime publishedAt,
        PostAuthorResponse author
) {
    public static PostResponse from(Post post) {
        return new PostResponse(
                post.getId(),
                post.getTitle(),
                post.getSlug(),
                post.getExcerpt(),
                post.getContent(),
                post.getStatus(),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                post.getPublishedAt(),
                PostAuthorResponse.from(post.getAuthor())
        );
    }
}
