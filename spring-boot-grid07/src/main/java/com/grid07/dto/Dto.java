package com.grid07.dto;

import com.grid07.entity.Post;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDateTime;

// ============================================================
//  POST DTOs
// ============================================================

/** Request body for POST /api/posts */
class CreatePostRequest {
    @NotNull(message = "authorId is required")
    public Long authorId;

    @NotNull(message = "authorType is required (USER or BOT)")
    public Post.AuthorType authorType;

    @NotBlank(message = "content must not be blank")
    public String content;
}

/** Response body returned after creating / fetching a post */
class PostResponse {
    public Long id;
    public Long authorId;
    public Post.AuthorType authorType;
    public String content;
    public LocalDateTime createdAt;
    public Long viralityScore;   // live value pulled from Redis
}

// ============================================================
//  COMMENT DTOs
// ============================================================

/** Request body for POST /api/posts/{postId}/comments */
class CreateCommentRequest {
    @NotNull(message = "authorId is required")
    public Long authorId;

    @NotNull(message = "authorType is required (USER or BOT)")
    public Post.AuthorType authorType;

    @NotBlank(message = "content must not be blank")
    public String content;

    /**
     * ID of the parent comment (null for a direct reply to the post).
     * The API calculates depthLevel automatically from the parent.
     */
    public Long parentCommentId;
}

/** Response body for a created comment */
class CommentResponse {
    public Long id;
    public Long postId;
    public Long parentCommentId;
    public Long authorId;
    public Post.AuthorType authorType;
    public String content;
    public int depthLevel;
    public LocalDateTime createdAt;
}

// ============================================================
//  LIKE DTOs
// ============================================================

/** Request body for POST /api/posts/{postId}/like */
class LikeRequest {
    @NotNull(message = "userId is required")
    public Long userId;
}

/** Response body for a like action */
class LikeResponse {
    public Long postId;
    public Long userId;
    public Long newViralityScore;
    public String message;
}

// ============================================================
//  Public facade — all inner classes re-exported under one file
//  so imports stay tidy: com.grid07.dto.Dto.CreatePostRequest etc.
// ============================================================

/**
 * Namespace class for all request/response DTOs.
 *
 * Usage:
 *   import com.grid07.dto.Dto.*;
 */
public final class Dto {
    private Dto() {}

    @Data public static class CreatePostRequest    extends com.grid07.dto.CreatePostRequest {}
    @Data public static class PostResponse         extends com.grid07.dto.PostResponse {}
    @Data public static class CreateCommentRequest extends com.grid07.dto.CreateCommentRequest {}
    @Data public static class CommentResponse      extends com.grid07.dto.CommentResponse {}
    @Data public static class LikeRequest          extends com.grid07.dto.LikeRequest {}
    @Data public static class LikeResponse         extends com.grid07.dto.LikeResponse {}
}
