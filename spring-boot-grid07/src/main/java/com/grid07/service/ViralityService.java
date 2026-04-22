package com.grid07.service;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Phase 2 – Virality Score Engine
 *
 * All score changes are atomic single-command INCRBY operations on Redis,
 * making them safe for concurrent callers without any locking overhead.
 *
 *   Bot Reply        → +1  point
 *   Human Like       → +20 points
 *   Human Comment    → +50 points
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ViralityService {

    private static final long BOT_REPLY_POINTS     = 1L;
    private static final long HUMAN_LIKE_POINTS    = 20L;
    private static final long HUMAN_COMMENT_POINTS = 50L;

    private final StringRedisTemplate redis;

    // ── Public API ──────────────────────────────────────────────────────────

    /**
     * Called when a bot posts a reply on a post.
     * @return the new virality score after increment
     */
    public Long recordBotReply(Long postId) {
        Long score = redis.opsForValue().increment(
                RedisKeys.viralityScore(postId), BOT_REPLY_POINTS);
        log.debug("Post {} virality +{} (bot reply) → {}", postId, BOT_REPLY_POINTS, score);
        return score;
    }

    /**
     * Called when a human user likes a post.
     * @return the new virality score after increment
     */
    public Long recordHumanLike(Long postId) {
        Long score = redis.opsForValue().increment(
                RedisKeys.viralityScore(postId), HUMAN_LIKE_POINTS);
        log.debug("Post {} virality +{} (human like) → {}", postId, HUMAN_LIKE_POINTS, score);
        return score;
    }

    /**
     * Called when a human user comments on a post.
     * @return the new virality score after increment
     */
    public Long recordHumanComment(Long postId) {
        Long score = redis.opsForValue().increment(
                RedisKeys.viralityScore(postId), HUMAN_COMMENT_POINTS);
        log.debug("Post {} virality +{} (human comment) → {}", postId, HUMAN_COMMENT_POINTS, score);
        return score;
    }

    /**
     * Reads the current virality score for display purposes.
     * Returns 0 if the key has not been initialised yet (no interactions).
     */
    public Long getScore(Long postId) {
        String raw = redis.opsForValue().get(RedisKeys.viralityScore(postId));
        return raw == null ? 0L : Long.parseLong(raw);
    }
}
