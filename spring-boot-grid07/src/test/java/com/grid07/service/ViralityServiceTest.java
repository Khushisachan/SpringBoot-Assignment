package com.grid07.service;

import com.grid07.EmbeddedRedisConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.*;

/**
 * Unit tests for the Virality Score Engine.
 * Verifies point values and accumulation are correct.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(EmbeddedRedisConfig.class)
class ViralityServiceTest {

    @Autowired
    private ViralityService viralityService;

    @Autowired
    private StringRedisTemplate redis;

    private static final Long POST_ID = 42L;

    @BeforeEach
    void cleanUp() {
        redis.delete("post:" + POST_ID + ":virality_score");
    }

    @Test
    @DisplayName("Bot reply adds exactly 1 point")
    void testBotReplyPoints() {
        Long score = viralityService.recordBotReply(POST_ID);
        assertThat(score).isEqualTo(1L);
    }

    @Test
    @DisplayName("Human like adds exactly 20 points")
    void testHumanLikePoints() {
        Long score = viralityService.recordHumanLike(POST_ID);
        assertThat(score).isEqualTo(20L);
    }

    @Test
    @DisplayName("Human comment adds exactly 50 points")
    void testHumanCommentPoints() {
        Long score = viralityService.recordHumanComment(POST_ID);
        assertThat(score).isEqualTo(50L);
    }

    @Test
    @DisplayName("Score accumulates correctly across multiple interactions")
    void testScoreAccumulation() {
        viralityService.recordBotReply(POST_ID);      // +1  = 1
        viralityService.recordBotReply(POST_ID);      // +1  = 2
        viralityService.recordHumanLike(POST_ID);     // +20 = 22
        viralityService.recordHumanComment(POST_ID);  // +50 = 72

        assertThat(viralityService.getScore(POST_ID)).isEqualTo(72L);
    }

    @Test
    @DisplayName("getScore returns 0 when no interactions have occurred")
    void testGetScoreForNewPost() {
        assertThat(viralityService.getScore(POST_ID)).isEqualTo(0L);
    }

    @Test
    @DisplayName("Multiple human likes accumulate correctly")
    void testMultipleLikes() {
        for (int i = 0; i < 5; i++) {
            viralityService.recordHumanLike(POST_ID);
        }
        assertThat(viralityService.getScore(POST_ID)).isEqualTo(100L); // 5 * 20
    }
}
