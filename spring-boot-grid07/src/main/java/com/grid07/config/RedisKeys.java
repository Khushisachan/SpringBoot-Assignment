package com.grid07.config;

/**
 * Central registry of all Redis key patterns used in the application.
 *
 * Keeping keys in one place makes it easy to:
 *  - Audit what we store
 *  - Change a naming scheme without hunting through service files
 *  - Document TTLs alongside the keys that use them
 */
public final class RedisKeys {

    private RedisKeys() {}   // utility class — no instantiation

    // ---------------------------------------------------------------
    // Phase 2 – Virality Engine
    // ---------------------------------------------------------------

    /**
     * Stores the real-time virality score of a post.
     * Type: STRING (integer counter)
     * TTL: none (persists until post is deleted)
     */
    public static String viralityScore(Long postId) {
        return "post:" + postId + ":virality_score";
    }

    // ---------------------------------------------------------------
    // Phase 2 – Atomic Locks / Guardrails
    // ---------------------------------------------------------------

    /**
     * Counts how many bot comments a post has received.
     * Horizontal Cap: must not exceed 100.
     * Type: STRING (integer counter via INCR)
     * TTL: none
     */
    public static String botCount(Long postId) {
        return "post:" + postId + ":bot_count";
    }

    /**
     * Cooldown key that prevents a specific bot from interacting with a
     * specific human more than once per 10 minutes.
     * Type: STRING ("1")
     * TTL: 600 seconds (10 minutes)
     */
    public static String cooldown(Long botId, Long humanId) {
        return "cooldown:bot_" + botId + ":human_" + humanId;
    }

    // ---------------------------------------------------------------
    // Phase 3 – Notification Engine
    // ---------------------------------------------------------------

    /**
     * Cooldown flag that records whether a notification was recently sent to
     * a user (within the last 15 minutes).
     * Type: STRING ("1")
     * TTL: 900 seconds (15 minutes)
     */
    public static String notifCooldown(Long userId) {
        return "notif_cooldown:user_" + userId;
    }

    /**
     * Redis List of pending (batched) notification strings for a user.
     * Messages are RPUSH-ed and LRANGE/DEL-ed by the CRON sweeper.
     * Type: LIST
     * TTL: none (cleared by the sweeper)
     */
    public static String pendingNotifs(Long userId) {
        return "user:" + userId + ":pending_notifs";
    }

    /**
     * Glob pattern used by the CRON sweeper to find all pending-notif keys.
     */
    public static final String PENDING_NOTIFS_PATTERN = "user:*:pending_notifs";

    // ---------------------------------------------------------------
    // Limits (constants used by guard-rail checks)
    // ---------------------------------------------------------------

    public static final long HORIZONTAL_CAP       = 100L;
    public static final int  VERTICAL_CAP          = 20;
    public static final long COOLDOWN_TTL_SECONDS  = 600L;   // 10 min
    public static final long NOTIF_TTL_SECONDS     = 900L;   // 15 min
}
