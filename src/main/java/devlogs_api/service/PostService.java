package devlogs_api.service;

import devlogs_api.dto.PostResponse;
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



@Service
public class PostService {


    private final PostRepository postRepository;
    private final UserRepository userRepository;

    public PostService(
            PostRepository postRepository,
            UserRepository userRepository
    ) {
        this.postRepository = postRepository;
        this.userRepository = userRepository;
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

        return postRepository.save(post);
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

        Post post = postRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Post not found"
            ));

        if (postRepository.existsBySlugAndIdNot(request.slug(), id)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "A post with this slug already exists"
            );
        }

        post.setTitle(request.title());
        post.setSlug(request.slug());
        post.setExcerpt(request.excerpt());
        post.setContent(request.content());

        return postRepository.save(post);
    }

    public void deletePost(Long id) {
        Post post = postRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Post not found"
            ));

        postRepository.delete(post);
    }


    @Transactional
    public Post publishPost(Long id) {
        Post post = postRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Post not found"
                ));

        if ("PUBLISHED".equals(post.getStatus())) {
            return post;
        }

        post.setStatus("PUBLISHED");

        // Store the first publication date.
        if (post.getPublishedAt() == null) {
            post.setPublishedAt(OffsetDateTime.now());
        }

        return postRepository.save(post);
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


}
