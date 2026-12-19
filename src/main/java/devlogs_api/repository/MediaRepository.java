package devlogs_api.repository;

import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaRepository extends JpaRepository<Media, UUID> {

    Page<Media> findByStatus(MediaStatus status, Pageable pageable);

    Page<Media> findByStatusAndContentTypeStartingWith(
            MediaStatus status, String prefix, Pageable pageable);

    @EntityGraph(attributePaths = "uploadedBy")
    Optional<Media> findWithUploaderById(UUID id);

    List<Media> findByObjectKeyIn(Collection<String> objectKeys);

    /** Unpublished files that no post uses and that are old enough to remove. */
    @Query(value = """
            select * from media m
            where ((m.status = 'PENDING' and m.updated_at < :pendingBefore)
                or (m.status = 'STAGED' and m.updated_at < :stagedBefore))
              and not exists (select 1 from post_media p where p.media_id = m.id)
            order by m.updated_at
            limit 100
            """, nativeQuery = true)
    List<Media> findAbandoned(
            @Param("pendingBefore") OffsetDateTime pendingBefore,
            @Param("stagedBefore") OffsetDateTime stagedBefore
    );

    @Modifying
    @Query(value = "delete from post_media where post_id = :postId", nativeQuery = true)
    void unlinkPost(@Param("postId") Long postId);

    @Modifying
    @Query(value = "insert into post_media (post_id, media_id) values (:postId, :mediaId)",
            nativeQuery = true)
    void linkToPost(@Param("postId") Long postId, @Param("mediaId") UUID mediaId);
}
