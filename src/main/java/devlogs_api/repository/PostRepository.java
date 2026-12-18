
package devlogs_api.repository;

import devlogs_api.model.Post;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

public interface PostRepository extends JpaRepository<Post, Long> {
    @EntityGraph(attributePaths = "author")
    @Query(value = "select p from Post p where p.status = 'PUBLISHED' order by coalesce(p.publishedAt, p.createdAt) desc, p.id desc",
            countQuery = "select count(p) from Post p where p.status = 'PUBLISHED'")
    Page<Post> findPublishedPage(Pageable pageable);

    boolean existsBySlug(String slug);

    Optional<Post> findBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, Long id);

    List<Post> findByStatusOrderByPublishedAtDesc(
            String status
    );

    Optional<Post> findBySlugAndStatus(
            String slug,
            String status
    );
}
