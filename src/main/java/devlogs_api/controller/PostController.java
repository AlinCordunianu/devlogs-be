package devlogs_api.controller;

import devlogs_api.dto.PostResponse;
import devlogs_api.service.PostService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
public class PostController {

    private final PostService postService;

    @GetMapping("/page")
    public Page<PostResponse> getPublishedPostsPage(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "9") int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, 50);
        if ((long) safePage * safeSize > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page offset is too large");
        }
        return postService.getPublishedPostsPaged(
                PageRequest.of(safePage, safeSize));
    }

    @GetMapping
    public List<PostResponse> getAllPosts() {
        return postService.getAllPosts()
                .stream()
                .map(PostResponse::from)
                .toList();
    }

    @GetMapping("/{slug}")
    public PostResponse getPostBySlug(@PathVariable String slug) {
        return postService.getPostBySlug(slug);
    }
}
