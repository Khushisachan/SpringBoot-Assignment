package com.grid07.service;

import com.grid07.EmbeddedRedisConfig;
import com.grid07.exception.GuardrailException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

/**
 * Tests for all three Phase 2 guardrails.
 *
 * Key test: testHorizontalCapUnder200ConcurrentRequests()
 *   - Fires 200 threads simultaneously
 *   - Asserts EXACTLY 100 succeed and EXACTLY 100 are rejected
 *   - This is the Race Condition (Spam Test) from Phase 4
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(EmbeddedRedisConfig.class)
class GuardrailServiceTest {

    @Autowired
    private GuardrailService guardrailService;

    @Autowired
    private StringRedisTemplate redis;

    private static final Long POST_ID  = 999L;
    private static final Long BOT_ID   = 10L;
    private static final Long HUMAN_ID = 20L;

    @BeforeEach
    void cleanRedis() {
        // Flush only the keys we use so tests are isolated
        redis.delete("post:" + POST_ID + ":bot_count");
        redis.delete("cooldown:bot_" + BOT_ID + ":human_" + HUMAN_ID);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Horizontal Cap
    // ════════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Horizontal Cap: first 100 requests succeed, 101st is rejected")
    void testHorizontalCapSequential() {
        for (int i = 0; i < 100; i++) {
            assertThatCode(() -> guardrailService.checkAndIncrementHorizontalCap(POST_ID))
                    .doesNotThrowAnyException();
        }

        // 101st must be rejected
        assertThatThrownBy(() -> guardrailService.checkAndIncrementHorizontalCap(POST_ID))
                .isInstanceOf(GuardrailException.class)
                .hasMessageContaining("maximum of 100");

        // Counter must stay at exactly 100 after the failed attempt
        assertThat(guardrailService.getBotCount(POST_ID)).isEqualTo(100L);
    }

    @Test
    @DisplayName("Horizontal Cap Race Condition: 200 concurrent bots → exactly 100 pass")
    void testHorizontalCapUnder200ConcurrentRequests() throws InterruptedException {
        int totalRequests = 200;
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(200);
        CountDownLatch startLatch = new CountDownLatch(1);   // all threads wait here
        CountDownLatch doneLatch  = new CountDownLatch(totalRequests);

        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < totalRequests; i++) {
            futures.add(executor.submit(() -> {
                try {
                    startLatch.await();  // all 200 threads released simultaneously
                    guardrailService.checkAndIncrementHorizontalCap(POST_ID);
                    successCount.incrementAndGet();
                } catch (GuardrailException e) {
                    rejectedCount.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            }));
        }

        startLatch.countDown();               // fire!
        doneLatch.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(successCount.get())
                .as("Exactly 100 bots should pass the horizontal cap")
                .isEqualTo(100);

        assertThat(rejectedCount.get())
                .as("Exactly 100 bots should be rejected")
                .isEqualTo(100);

        assertThat(guardrailService.getBotCount(POST_ID))
                .as("Redis counter must be exactly 100 after the storm")
                .isEqualTo(100L);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Vertical Cap
    // ════════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Vertical Cap: depth ≤ 20 is allowed")
    void testVerticalCapAllowed() {
        assertThatCode(() -> guardrailService.checkVerticalCap(1)).doesNotThrowAnyException();
        assertThatCode(() -> guardrailService.checkVerticalCap(20)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Vertical Cap: depth 21 is rejected")
    void testVerticalCapRejected() {
        assertThatThrownBy(() -> guardrailService.checkVerticalCap(21))
                .isInstanceOf(GuardrailException.class)
                .hasMessageContaining("depth 20");
    }

    @Test
    @DisplayName("Vertical Cap: depth 100 is rejected")
    void testVerticalCapHardLimit() {
        assertThatThrownBy(() -> guardrailService.checkVerticalCap(100))
                .isInstanceOf(GuardrailException.class);
    }

    // ════════════════════════════════════════════════════════════════════════
    //  Cooldown Cap
    // ════════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Cooldown Cap: first interaction is allowed")
    void testCooldownFirstInteraction() {
        assertThatCode(() -> guardrailService.checkAndSetCooldown(BOT_ID, HUMAN_ID))
                .doesNotThrowAnyException();
        assertThat(guardrailService.isCooldownActive(BOT_ID, HUMAN_ID)).isTrue();
    }

    @Test
    @DisplayName("Cooldown Cap: second interaction within 10 min is rejected")
    void testCooldownSecondInteractionRejected() {
        guardrailService.checkAndSetCooldown(BOT_ID, HUMAN_ID);  // first — ok

        assertThatThrownBy(() -> guardrailService.checkAndSetCooldown(BOT_ID, HUMAN_ID))
                .isInstanceOf(GuardrailException.class)
                .hasMessageContaining("10 minutes");
    }

    @Test
    @DisplayName("Cooldown Cap: different bots are independent")
    void testCooldownDifferentBotsAreIndependent() {
        guardrailService.checkAndSetCooldown(BOT_ID, HUMAN_ID);  // bot 10

        // bot 11 should be allowed even though bot 10 is on cooldown
        assertThatCode(() -> guardrailService.checkAndSetCooldown(11L, HUMAN_ID))
                .doesNotThrowAnyException();

        redis.delete("cooldown:bot_11:human_" + HUMAN_ID);
    }
}
