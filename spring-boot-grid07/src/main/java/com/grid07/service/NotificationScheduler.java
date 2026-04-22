package com.grid07.service;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Phase 3 – CRON Sweeper
 *
 * Runs every 5 minutes (simulating the 15-minute production sweep as stated
 * in the assignment). Scans Redis for all users with pending notifications,
 * consolidates them into a summary log line, then clears the list.
 *
 * Scheduling note:
 *   fixedDelay vs fixedRate:
 *   - fixedDelay = gap between end of last execution and start of next
 *   - fixedRate  = gap between start times (can overlap if slow)
 *   We use fixedDelay to avoid overlap if Redis is temporarily slow.
 *
 * Production alternative: replace with a cron expression like
 *   @Scheduled(cron = "0 0/15 * * * *")   // every 15 min
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationScheduler {

    private final StringRedisTemplate redis;

    /**
     * Sweeps all pending notification lists every 5 minutes.
     *
     * Steps:
     *   1. KEYS user:*:pending_notifs          — find all users with batched messages
     *   2. LRANGE user:{id}:pending_notifs 0 -1 — read all messages atomically
     *   3. Log the summarised notification
     *   4. DEL user:{id}:pending_notifs         — clear the list
     */
    @Scheduled(fixedDelay = 5 * 60 * 1000)   // 5 minutes in milliseconds
    public void sweepPendingNotifications() {
        log.info("[CRON] Notification sweeper started...");

        Set<String> keys = redis.keys(RedisKeys.PENDING_NOTIFS_PATTERN);

        if (keys == null || keys.isEmpty()) {
            log.info("[CRON] No pending notifications found. Sweep complete.");
            return;
        }

        for (String key : keys) {
            // Extract userId from key pattern "user:{id}:pending_notifs"
            Long userId = extractUserId(key);
            if (userId == null) continue;

            // Read all pending messages atomically
            List<String> messages = redis.opsForList().range(key, 0, -1);
            if (messages == null || messages.isEmpty()) continue;

            // Delete the list immediately so new messages are not lost
            redis.delete(key);

            // Build summary log
            int total = messages.size();
            String firstMessage = messages.get(0);

            // Extract the bot name from the first message (format: "Bot X ...")
            String firstBotName = extractBotName(firstMessage);

            if (total == 1) {
                log.info("[NOTIFICATION] Summarised Push Notification to User {}: \"{}\"",
                        userId, firstMessage);
            } else {
                log.info("[NOTIFICATION] Summarised Push Notification to User {}: " +
                        "\"{} and [{}] others interacted with your posts.\"",
                        userId, firstBotName, total - 1);
            }
        }

        log.info("[CRON] Notification sweep complete. Processed {} user(s).", keys.size());
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /**
     * Parses the userId out of a key like "user:42:pending_notifs".
     */
    private Long extractUserId(String key) {
        try {
            String[] parts = key.split(":");
            return Long.parseLong(parts[1]);
        } catch (Exception e) {
            log.warn("Could not parse userId from key: {}", key);
            return null;
        }
    }

    /**
     * Extracts the bot name from a notification string.
     * Expected format: "Bot <name> replied to your post" or similar.
     */
    private String extractBotName(String message) {
        if (message == null) return "A bot";
        // Simple extraction — everything up to the third word
        String[] words = message.split("\\s+");
        return words.length >= 2 ? words[0] + " " + words[1] : message;
    }
}
