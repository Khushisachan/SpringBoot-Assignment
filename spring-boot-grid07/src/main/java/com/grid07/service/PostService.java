package com.grid07.service;

import com.grid07.entity.*;
import com.grid07.exception.ResourceNotFoundException;
import com.grid07.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Core business logic for posts, comments, and likes.
 *
 * Data Integrity Contract (Phase 4):
 *   - Redis guardrails are checked BEFORE any DB transaction is opened.
 *   - The DB @Transactional boundary wraps ONLY the PostgreSQL insert.
 *   - If the DB commit fails we manually decrement the Redis counter to
 *     keep Redis and PostgreSQL in sync (compensating transaction pattern).
 *
 * This means:
 *   Redis acts as the gatekeeper → PostgreSQL is the source of truth.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PostService {

    private final PostRepository      postRepository;
    private final CommentRepository   commentRepository;
    private final PostLikeRepository  postLikeRepository;
    private final UserRepository      userRepository;
    private final BotRepository       botRepository;

    private final GuardrailService    guardrailService;
    private final ViralityService     viralityService;
    private final NotificationService notificationService;

    // ════════════════════════════════════════════════════════════════════════
    //  Phase 1 – POST
    // ════════════════════════════════════════════════════════════════════════

    /**
     * Creates a new post authored by a User or Bot.
     * No guardrails apply here — posts are unrestricted.
     */
    @Transactional
    public Post createPost(Long authorId, Post.AuthorType authorType, String content) {
        // Validate author exists
        validateAuthor(authorId, authorType);

        Post post = Post.builder()
                .authorId(authorId)
                .authorType(authorType)
                .content(content)
                .build();

        Post saved = postRepository.save(post);
        log.info("Created post {} by {} {}", saved.getId(), authorType, authorId);
        return saved;
    }

    public Post getPost(Long postId) {
        return postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post not found: " + postId));
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Phase 1 – COMMENT  (+ Phase 2 guardrails for bot comments)
    // ════════════════════════════════════════════════════════════════════════

    /**
     * Adds a comment to a post.
     *
     * For BOT authors the following guardrails are enforced BEFORE the DB write:
     *   1. Horizontal Cap  — post must have < 100 bot comments
     *   2. Vertical Cap    — thread depth must be ≤ 20
     *   3. Cooldown Cap    — bot must not have interacted with the post's human
     *                        author in the last 10 minutes
     *
     * For human authors only the virality score is updated (+50) and the
     * notification engine is bypassed (notifications go human→human, out of scope).
     */
    public Comment addComment(Long postId, Long authorId,
                              Post.AuthorType authorType, String content,
                              Long parentCommentId) {

        // Validate post exists
        Post post = getPost(postId);

        // Calculate depth level
        int depthLevel = calculateDepth(parentCommentId);

        if (authorType == Post.AuthorType.BOT) {
            return addBotComment(post, authorId, content, parentCommentId, depthLevel);
        } else {
            return addHumanComment(post, authorId, content, parentCommentId, depthLevel);
        }
    }

    /**
     * Bot comment path — all three guardrails enforced.
     *
     * Order of operations:
     *   1. Check vertical cap (pure integer comparison, no Redis)
     *   2. Check + increment horizontal cap (atomic Redis INCR)
     *   3. Resolve the human owner of the post for the cooldown check
     *   4. Check + set cooldown (atomic Redis SET NX EX)
     *   5. Persist to PostgreSQL inside a transaction
     *   6. Update virality score (+1)
     *   7. Fire notification engine
     *
     * If step 5 (DB write) fails we compensate by decrementing the Redis
     * horizontal counter so it does not drift from the actual DB count.
     */
    private Comment addBotComment(Post post, Long botId, String content,
                                  Long parentCommentId, int depthLevel) {

        // Validate bot exists
        Bot bot = botRepository.findById(botId)
                .orElseThrow(() -> new ResourceNotFoundException("Bot not found: " + botId));

        // ── Guardrail 2: Vertical Cap ────────────────────────────────────────
        guardrailService.checkVerticalCap(depthLevel);

        // ── Guardrail 1: Horizontal Cap (atomic INCR) ────────────────────────
        guardrailService.checkAndIncrementHorizontalCap(post.getId());

        // ── Guardrail 3: Cooldown Cap ────────────────────────────────────────
        // The cooldown is between the bot and the human who OWNS the post.
        // If the post was authored by another bot we skip the cooldown check.
        Long humanPostOwnerId = resolveHumanOwner(post);
        if (humanPostOwnerId != null) {
            try {
                guardrailService.checkAndSetCooldown(botId, humanPostOwnerId);
            } catch (Exception e) {
                // Cooldown hit — roll back the horizontal counter increment
                guardrailService.decrementBotCount(post.getId());
                throw e;
            }
        }

        // ── Persist to PostgreSQL (transactional) ────────────────────────────
        Comment comment;
        try {
            comment = persistComment(post.getId(), botId, Post.AuthorType.BOT,
                    content, parentCommentId, depthLevel);
        } catch (Exception dbEx) {
            // DB failed — compensate Redis horizontal counter
            guardrailService.decrementBotCount(post.getId());
            log.error("DB write failed for bot comment on post {}. Redis counter rolled back.", post.getId());
            throw dbEx;
        }

        // ── Virality Score +1 ────────────────────────────────────────────────
        viralityService.recordBotReply(post.getId());

        // ── Notification Engine ──────────────────────────────────────────────
        if (humanPostOwnerId != null) {
            String msg = bot.getName() + " replied to your post";
            notificationService.handleBotInteractionNotification(humanPostOwnerId, bot.getName(), msg);
        }

        log.info("Bot {} commented on post {} (depth {})", botId, post.getId(), depthLevel);
        return comment;
    }

    /**
     * Human comment path — no guardrails, just virality update.
     */
    private Comment addHumanComment(Post post, Long userId, String content,
                                    Long parentCommentId, int depthLevel) {
        validateAuthor(userId, Post.AuthorType.USER);
        Comment comment = persistComment(post.getId(), userId, Post.AuthorType.USER,
                content, parentCommentId, depthLevel);

        // Virality: human comment → +50
        viralityService.recordHumanComment(post.getId());

        log.info("User {} commented on post {} (depth {})", userId, post.getId(), depthLevel);
        return comment;
    }

    @Transactional
    protected Comment persistComment(Long postId, Long authorId, Post.AuthorType authorType,
                                     String content, Long parentCommentId, int depthLevel) {
        Comment comment = Comment.builder()
                .postId(postId)
                .authorId(authorId)
                .authorType(authorType)
                .content(content)
                .parentCommentId(parentCommentId)
                .depthLevel(depthLevel)
                .build();
        return commentRepository.save(comment);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Phase 1 – LIKE
    // ════════════════════════════════════════════════════════════════════════

    /**
     * Records a human like on a post.
     * Duplicate likes from the same user are rejected (409 Conflict via DB unique constraint).
     * Virality score increases by +20.
     */
    @Transactional
    public PostLike likePost(Long postId, Long userId) {
        // Validate both exist
        getPost(postId);
        userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        if (postLikeRepository.existsByPostIdAndUserId(postId, userId)) {
            throw new IllegalStateException("User " + userId + " has already liked post " + postId);
        }

        PostLike like = PostLike.builder().postId(postId).userId(userId).build();
        PostLike saved = postLikeRepository.save(like);

        // Virality: human like → +20
        viralityService.recordHumanLike(postId);

        log.info("User {} liked post {}", userId, postId);
        return saved;
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Helpers
    // ════════════════════════════════════════════════════════════════════════

    /**
     * Calculates the depth level of a new comment.
     *   - No parent → depth 1 (direct reply to post)
     *   - Has parent → parent.depthLevel + 1
     */
    private int calculateDepth(Long parentCommentId) {
        if (parentCommentId == null) return 1;
        Comment parent = commentRepository.findById(parentCommentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Parent comment not found: " + parentCommentId));
        return parent.getDepthLevel() + 1;
    }

    /**
     * Returns the userId of the human who authored the post.
     * Returns null if the post was authored by a bot (no cooldown needed).
     */
    private Long resolveHumanOwner(Post post) {
        if (post.getAuthorType() == Post.AuthorType.USER) {
            return post.getAuthorId();
        }
        return null;
    }

    /**
     * Validates that the author (User or Bot) exists in PostgreSQL.
     */
    private void validateAuthor(Long authorId, Post.AuthorType authorType) {
        if (authorType == Post.AuthorType.USER) {
            userRepository.findById(authorId)
                    .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authorId));
        } else {
            botRepository.findById(authorId)
                    .orElseThrow(() -> new ResourceNotFoundException("Bot not found: " + authorId));
        }
    }

    // ── Utility queries ──────────────────────────────────────────────────────

    public List<Comment> getComments(Long postId) {
        getPost(postId); // ensure post exists
        return commentRepository.findByPostId(postId);
    }
}
