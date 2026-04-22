package com.grid07.service;

import com.grid07.EmbeddedRedisConfig;
import com.grid07.config.RedisKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Tests for the Phase 3 Notification Throttler.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(EmbeddedRedisConfig.class)
class NotificationServiceTest {

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private StringRedisTemplate redis;

    private static final Long USER_ID = 77L;
    private static final String BOT_NAME = "AlphaBot";
    private static final String MESSAGE  = "AlphaBot replied to your post";

    @BeforeEach
    void cleanUp() {
        redis.delete(RedisKeys.notifCooldown(USER_ID));
        redis.delete(RedisKeys.pendingNotifs(USER_ID));
    }

    @Test
    @DisplayName("First notification is sent immediately (no cooldown key set yet)")
    void testFirstNotificationSentImmediately() {
        // No cooldown key → should NOT push to pending list
        notificationService.handleBotInteractionNotification(USER_ID, BOT_NAME, MESSAGE);

        // Pending list must be empty
        List<String> pending = redis.opsForList().range(RedisKeys.pendingNotifs(USER_ID), 0, -1);
        assertThat(pending).isEmpty();

        // Cooldown key must now be set
        assertThat(redis.hasKey(RedisKeys.notifCooldown(USER_ID))).isTrue();
    }

    @Test
    @DisplayName("Second notification within cooldown window is batched to the list")
    void testSecondNotificationBatched() {
        // First notification — sets cooldown
        notificationService.handleBotInteractionNotification(USER_ID, BOT_NAME, MESSAGE);

        // Second notification — cooldown active → batched
        String message2 = "BetaBot liked your post";
        notificationService.handleBotInteractionNotification(USER_ID, "BetaBot", message2);

        List<String> pending = redis.opsForList().range(RedisKeys.pendingNotifs(USER_ID), 0, -1);
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0)).isEqualTo(message2);
    }

    @Test
    @DisplayName("Multiple batched notifications all appear in the pending list")
    void testMultipleBatchedNotifications() {
        // First → sent immediately
        notificationService.handleBotInteractionNotification(USER_ID, BOT_NAME, MESSAGE);

        // Next 4 → all batched
        for (int i = 1; i <= 4; i++) {
            notificationService.handleBotInteractionNotification(
                    USER_ID, "Bot" + i, "Bot" + i + " replied to your post");
        }

        List<String> pending = redis.opsForList().range(RedisKeys.pendingNotifs(USER_ID), 0, -1);
        assertThat(pending).hasSize(4);
    }

    @Test
    @DisplayName("Different users have independent cooldowns")
    void testDifferentUsersAreIndependent() {
        // Set cooldown for user 77
        notificationService.handleBotInteractionNotification(USER_ID, BOT_NAME, MESSAGE);

        Long otherUserId = 88L;
        redis.delete(RedisKeys.notifCooldown(otherUserId));
        redis.delete(RedisKeys.pendingNotifs(otherUserId));

        // User 88 should still get immediate notification
        notificationService.handleBotInteractionNotification(otherUserId, BOT_NAME, MESSAGE);

        List<String> pendingOther = redis.opsForList()
                .range(RedisKeys.pendingNotifs(otherUserId), 0, -1);
        assertThat(pendingOther).isEmpty();

        redis.delete(RedisKeys.notifCooldown(otherUserId));
        redis.delete(RedisKeys.pendingNotifs(otherUserId));
    }
}
