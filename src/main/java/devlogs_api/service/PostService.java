package devlogs_api.service;

import devlogs_api.dto.PostResponse;
import devlogs_api.model.Media;
import devlogs_api.model.MediaStatus;
import devlogs_api.model.Post;
import devlogs_api.repository.PostRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import devlogs_api.dto.CreatePostRequest;
import devlogs_api.dto.UpdatePostRequest;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.time.OffsetDateTime;
import org.springframework.transaction.annotation.Transactional;
import devlogs_api.model.User;
import devlogs_api.repository.UserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.support.TransactionTemplate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;



@Service
public class PostService {


    private final PostRepository postRepository;
    private final UserRepository userRepository;

    private final PostMediaService postMedia;
    private final TransactionTemplate transaction;
    private final EntityManager entityManager;

    public PostService(
            PostRepository postRepository,
            UserRepository userRepository,
            PostMediaService postMedia,
            TransactionTemplate transaction,
            EntityManager entityManager
    ) {
        this.postRepository = postRepository;
        this.userRepository = userRepository;
        this.postMedia = postMedia;
        this.transaction = transaction;
        this.entityManager = entityManager;
    }



    public Post createPost(
            CreatePostRequest request,
            Authentication authentication
    ) {
        if (postRepository.existsBySlug(request.slug())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A post with this slug already exists"
            );
        }

        User author = userRepository
                .findByEmail(authentication.getName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user not found"
                ));

        Post post = Post.builder()
                .title(request.title())
                .slug(request.slug())
                .excerpt(request.excerpt())
                .content(request.content())
                .author(author)
                .build();

        return transaction.execute(status -> {
            Post saved = postRepository.save(post);
            postMedia.link(saved.getId(), postMedia.resolve(saved.getContent()).media());
            return saved;
        });
    }


    public List<Post> getAllPosts() {
        return postRepository
                .findByStatusOrderByPublishedAtDesc("PUBLISHED");
    }


    public Page<Post> getAllPostsPaged(Pageable pageable) {
        return postRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Page<PostResponse> getPublishedPostsPaged(Pageable pageable) {
        return postRepository.findPublishedPage(pageable).map(PostResponse::from);
    }


    public PostResponse getPostBySlug(String slug) {
        Post post = postRepository
                .findBySlugAndStatus(slug, "PUBLISHED")
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Post not found"
                ));

        return PostResponse.from(post);
    }


    public Post updatePost(Long id, UpdatePostRequest request) {

        Post current = findPost(id);

        if (postRepository.existsBySlugAndIdNot(request.slug(), id)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "A post with this slug already exists"
            );
        }

        // New images of a live article must be public before it shows them.
        if ("PUBLISHED".equals(current.getStatus())) {
            postMedia.publish(postMedia.requireAll(request.content()));
        }

        return transaction.execute(status -> {
            Post post = lockPost(id);
            List<Media> media = postMedia.resolve(request.content()).media();

            // Someone else published the article while this request was running.
            if ("PUBLISHED".equals(post.getStatus())
                    && media.stream().anyMatch(item -> item.getStatus() != MediaStatus.PUBLIC)) {
                throw changedMeanwhile();
            }

            post.setTitle(request.title());
            post.setSlug(request.slug());
            post.setExcerpt(request.excerpt());
            post.setContent(request.content());
            postMedia.link(id, media);

            return postRepository.save(post);
        });
    }

    public void deletePost(Long id) {
        Post post = postRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Post not found"
            ));

        postRepository.delete(post);
    }


    /**
     * The images are copied to the public bucket first, outside any database
     * transaction. The post stays a draft unless all of them arrive.
     */
    public Post publishPost(Long id) {
        Post current = findPost(id);

        if ("PUBLISHED".equals(current.getStatus())) {
            return current;
        }

        String content = current.getContent();
        List<Media> media = postMedia.requireAll(content);
        postMedia.publish(media);

        return transaction.execute(status -> {
            Post post = lockPost(id);

            if (!content.equals(post.getContent())) {
                throw changedMeanwhile();
            }

            post.setStatus("PUBLISHED");

            // Store the first publication date.
            if (post.getPublishedAt() == null) {
                post.setPublishedAt(OffsetDateTime.now());
            }

            postMedia.link(id, media);
            return postRepository.save(post);
        });
    }

    @Transactional
    public Post unpublishPost(Long id) {
        Post post = postRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Post not found"
                ));

        if ("DRAFT".equals(post.getStatus())) {
            return post;
        }

        post.setStatus("DRAFT");

        // Keep the original publication date.
        return postRepository.save(post);
    }


    public PostResponse getAdminPostById(Long id) {
        Post post = postRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Post not found"
                ));

        return PostResponse.from(post);
    }


    private Post findPost(Long id) {
        return postRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Post not found"
                ));
    }

    /** Re-reads the row, which may already be cached from earlier in the request. */
    private Post lockPost(Long id) {
        Post post = findPost(id);
        entityManager.refresh(post, LockModeType.PESSIMISTIC_WRITE);
        return post;
    }

    private static ResponseStatusException changedMeanwhile() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "The article changed while it was being saved. Try again"
        );
    }

}
