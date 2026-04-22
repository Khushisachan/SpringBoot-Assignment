package com.grid07.service;

import com.grid07.config.RedisKeys;
import com.grid07.exception.GuardrailException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Phase 2 – Atomic Locks / Guardrails
 *
 * ┌─────────────────────────────────────────────────────────────────┐
 * │  THREAD-SAFETY DESIGN                                           │
 * │                                                                 │
 * │  All three guardrails are enforced with atomic Redis commands:  │
 * │                                                                 │
 * │  1. Horizontal Cap (≤100 bot comments per post)                 │
 * │     Uses INCR (atomic) on post:{id}:bot_count.                  │
 * │     After INCR, if the returned value > 100 we immediately      │
 * │     DECR to undo and throw 429. This guarantees that exactly    │
 * │     100 bots can pass, even under 200 concurrent requests.      │
 * │                                                                 │
 * │  2. Vertical Cap (≤20 depth levels)                             │
 * │     Pure integer comparison on the depth supplied by the        │
 * │     caller — no Redis needed, always safe.                      │
 * │                                                                 │
 * │  3. Cooldown Cap (bot↔human, once per 10 min)                   │
 * │     Uses SET NX EX (set-if-not-exists with TTL) — a single      │
 * │     atomic Redis command that returns true only for the first   │
 * │     caller; all others get false and are rejected.              │
 * └─────────────────────────────────────────────────────────────────┘
 *
 * Key insight: INCR and SET NX EX are single Redis commands, so they
 * are guaranteed atomic by the Redis single-threaded command processor.
 * No Lua scripts or MULTI/EXEC blocks are needed for these patterns.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GuardrailService {

    private final StringRedisTemplate redis;

    // ── 1. Horizontal Cap ───────────────────────────────────────────────────

    /**
     * Atomically increments the bot-comment counter for a post.
     * Throws GuardrailException (429) if the result would exceed 100.
     *
     * Pattern:
     *   count = INCR post:{id}:bot_count
     *   if count > 100:
     *       DECR post:{id}:bot_count   ← undo so the counter stays accurate
     *       throw 429
     */
    public void checkAndIncrementHorizontalCap(Long postId) {
        String key = RedisKeys.botCount(postId);
        Long count = redis.opsForValue().increment(key);   // atomic INCR

        if (count != null && count > RedisKeys.HORIZONTAL_CAP) {
            redis.opsForValue().decrement(key);            // atomic DECR — undo
            log.warn("Horizontal cap hit for post {}: count was {}", postId, count);
            throw new GuardrailException(
                    "Post " + postId + " has reached the maximum of "
                    + RedisKeys.HORIZONTAL_CAP + " bot replies.");
        }

        log.debug("Bot count for post {} is now {}", postId, count);
    }

    /**
     * Decrements the bot counter (called on rollback so the counter stays
     * consistent when the DB transaction fails after Redis was already updated).
     */
    public void decrementBotCount(Long postId) {
        redis.opsForValue().decrement(RedisKeys.botCount(postId));
    }

    /**
     * Returns the current bot comment count (for testing / monitoring).
     */
    public long getBotCount(Long postId) {
        String raw = redis.opsForValue().get(RedisKeys.botCount(postId));
        return raw == null ? 0L : Long.parseLong(raw);
    }

    // ── 2. Vertical Cap ─────────────────────────────────────────────────────

    /**
     * Validates that the requested depth level does not exceed 20.
     * @param depthLevel the level that the new comment would occupy
     */
    public void checkVerticalCap(int depthLevel) {
        if (depthLevel > RedisKeys.VERTICAL_CAP) {
            log.warn("Vertical cap hit: attempted depth {}", depthLevel);
            throw new GuardrailException(
                    "Comment thread cannot exceed depth " + RedisKeys.VERTICAL_CAP
                    + ". Requested depth: " + depthLevel);
        }
    }

    // ── 3. Cooldown Cap ─────────────────────────────────────────────────────

    /**
     * Enforces the 10-minute cooldown between a specific bot and a specific human.
     *
     * Uses SET NX EX (setIfAbsent with TTL) — single atomic Redis command.
     *   - Returns TRUE  → key did not exist → first interaction → allowed, key now set with 10-min TTL
     *   - Returns FALSE → key already exists → cooldown active → rejected with 429
     */
    public void checkAndSetCooldown(Long botId, Long humanId) {
        String key = RedisKeys.cooldown(botId, humanId);
        Boolean set = redis.opsForValue()
                .setIfAbsent(key, "1", Duration.ofSeconds(RedisKeys.COOLDOWN_TTL_SECONDS));

        if (Boolean.FALSE.equals(set)) {
            log.warn("Cooldown active: bot {} → human {}", botId, humanId);
            throw new GuardrailException(
                    "Bot " + botId + " must wait 10 minutes before interacting "
                    + "with user " + humanId + " again.");
        }

        log.debug("Cooldown set: bot {} → human {} for {} seconds",
                botId, humanId, RedisKeys.COOLDOWN_TTL_SECONDS);
    }

    /**
     * Check if cooldown is currently active (used in tests / monitoring).
     */
    public boolean isCooldownActive(Long botId, Long humanId) {
        return Boolean.TRUE.equals(redis.hasKey(RedisKeys.cooldown(botId, humanId)));
    }
}
