package com.grid07.service;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Phase 3 – Notification Engine (Redis Throttler side)
 *
 * When a bot interacts with a human user's post this service decides
 * whether to send the notification immediately or batch it.
 *
 * Logic:
 *   1. Check if user:{id}:notif_cooldown key exists in Redis.
 *      - Key ABSENT  → no recent notification → send immediately, set 15-min cooldown key.
 *      - Key PRESENT → cooldown active → push message to user:{id}:pending_notifs list.
 *
 * The pending_notifs list is drained by {@link NotificationScheduler} every 5 minutes.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private final StringRedisTemplate redis;

    /**
     * Routes a bot-interaction notification for the given user.
     *
     * @param userId  the human whose post was interacted with
     * @param botName the display name of the interacting bot
     * @param message a human-readable description (e.g. "Bot Alpha replied to your post")
     */
    public void handleBotInteractionNotification(Long userId, String botName, String message) {
        String cooldownKey    = RedisKeys.notifCooldown(userId);
        String pendingListKey = RedisKeys.pendingNotifs(userId);

        // SET NX EX → atomic "set if absent with TTL"
        Boolean isFirstInWindow = redis.opsForValue()
                .setIfAbsent(cooldownKey, "1", Duration.ofSeconds(RedisKeys.NOTIF_TTL_SECONDS));

        if (Boolean.TRUE.equals(isFirstInWindow)) {
            // No recent notification — send immediately (simulated by console log)
            log.info("[NOTIFICATION] Push Notification Sent to User {} — \"{}\"", userId, message);
        } else {
            // User already notified within 15 min — batch it
            redis.opsForList().rightPush(pendingListKey, message);
            log.debug("[NOTIFICATION] Batched for User {}: \"{}\"", userId, message);
        }
    }
}
