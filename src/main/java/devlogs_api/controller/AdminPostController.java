package devlogs_api.controller;

import devlogs_api.dto.CreatePostRequest;
import devlogs_api.dto.UpdatePostRequest;
import devlogs_api.dto.PostResponse;
import devlogs_api.service.PostService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;

@RestController
@RequestMapping("/api/admin/posts")
@RequiredArgsConstructor
public class AdminPostController {

    private final PostService postService;


    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PostResponse createPost(
            @Valid @RequestBody CreatePostRequest request,
            Authentication authentication
    ) {
        return PostResponse.from(
                postService.createPost(request, authentication)
        );
    }


    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN')")
    @PutMapping("/{id}")
    public PostResponse updatePost(
            @PathVariable Long id,
            @Valid @RequestBody UpdatePostRequest request
    ) {
        return PostResponse.from(
                postService.updatePost(id, request)
        );
    }

    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN')")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePost(@PathVariable Long id) {
        postService.deletePost(id);
    }


    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER', 'VIEWER')")
    @GetMapping
    public Page<PostResponse> getAllPosts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return postService.getAllPostsPaged(
                PageRequest.of(page, size)
        ).map(PostResponse::from);
    }


    @PatchMapping("/{id}/publish")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN')")
    public PostResponse publishPost(@PathVariable Long id) {
        return PostResponse.from(
                postService.publishPost(id)
        );
    }

    @PatchMapping("/{id}/unpublish")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN')")
    public PostResponse unpublishPost(@PathVariable Long id) {
        return PostResponse.from(
                postService.unpublishPost(id)
        );
    }


    @GetMapping("/{id}")
    @PreAuthorize(
            "hasAnyRole('SUPERADMIN', 'ADMIN', 'CONTENT_MANAGER', 'VIEWER')"
    )
    public PostResponse getPostById(@PathVariable Long id) {
        return postService.getAdminPostById(id);
    }




}