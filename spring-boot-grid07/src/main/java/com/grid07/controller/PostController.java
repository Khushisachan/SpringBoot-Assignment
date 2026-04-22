package com.grid07.controller;

import com.grid07.entity.Comment;
import com.grid07.entity.Post;
import com.grid07.entity.PostLike;
import com.grid07.service.PostService;
import com.grid07.service.ViralityService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 1 – Standard REST Endpoints
 *
 *   POST /api/posts                      → create a post
 *   POST /api/posts/{postId}/comments    → add a comment (human or bot)
 *   POST /api/posts/{postId}/like        → like a post
 *   GET  /api/posts/{postId}             → get post with virality score
 *   GET  /api/posts/{postId}/comments    → list all comments on a post
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class PostController {

    private final PostService    postService;
    private final ViralityService viralityService;

    // ── POST /api/posts ──────────────────────────────────────────────────────

    @PostMapping("/posts")
    public ResponseEntity<Post> createPost(@Valid @RequestBody CreatePostRequest req) {
        Post post = postService.createPost(req.getAuthorId(), req.getAuthorType(), req.getContent());
        return ResponseEntity.status(HttpStatus.CREATED).body(post);
    }

    // ── GET /api/posts/{postId} ──────────────────────────────────────────────

    @GetMapping("/posts/{postId}")
    public ResponseEntity<Map<String, Object>> getPost(@PathVariable Long postId) {
        Post post = postService.getPost(postId);
        Long virality = viralityService.getScore(postId);

        Map<String, Object> response = new HashMap<>();
        response.put("post", post);
        response.put("viralityScore", virality);
        return ResponseEntity.ok(response);
    }

    // ── POST /api/posts/{postId}/comments ────────────────────────────────────

    @PostMapping("/posts/{postId}/comments")
    public ResponseEntity<Comment> addComment(
            @PathVariable Long postId,
            @Valid @RequestBody CreateCommentRequest req) {

        Comment comment = postService.addComment(
                postId,
                req.getAuthorId(),
                req.getAuthorType(),
                req.getContent(),
                req.getParentCommentId()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(comment);
    }

    // ── GET /api/posts/{postId}/comments ─────────────────────────────────────

    @GetMapping("/posts/{postId}/comments")
    public ResponseEntity<List<Comment>> getComments(@PathVariable Long postId) {
        return ResponseEntity.ok(postService.getComments(postId));
    }

    // ── POST /api/posts/{postId}/like ────────────────────────────────────────

    @PostMapping("/posts/{postId}/like")
    public ResponseEntity<Map<String, Object>> likePost(
            @PathVariable Long postId,
            @Valid @RequestBody LikeRequest req) {

        PostLike like = postService.likePost(postId, req.getUserId());
        Long newScore = viralityService.getScore(postId);

        Map<String, Object> response = new HashMap<>();
        response.put("like", like);
        response.put("newViralityScore", newScore);
        response.put("message", "Post liked successfully. Virality score +20.");
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // ── Inner DTO classes ────────────────────────────────────────────────────

    @Data
    public static class CreatePostRequest {
        @NotNull(message = "authorId is required")
        private Long authorId;

        @NotNull(message = "authorType is required (USER or BOT)")
        private Post.AuthorType authorType;

        @NotBlank(message = "content must not be blank")
        private String content;
    }

    @Data
    public static class CreateCommentRequest {
        @NotNull(message = "authorId is required")
        private Long authorId;

        @NotNull(message = "authorType is required (USER or BOT)")
        private Post.AuthorType authorType;

        @NotBlank(message = "content must not be blank")
        private String content;

        private Long parentCommentId;  // null = direct reply to post
    }

    @Data
    public static class LikeRequest {
        @NotNull(message = "userId is required")
        private Long userId;
    }
}
