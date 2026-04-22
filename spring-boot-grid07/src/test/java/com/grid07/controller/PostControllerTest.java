package com.grid07.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.grid07.EmbeddedRedisConfig;
import com.grid07.entity.Bot;
import com.grid07.entity.Post;
import com.grid07.entity.User;
import com.grid07.repository.BotRepository;
import com.grid07.repository.PostRepository;
import com.grid07.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(EmbeddedRedisConfig.class)
class PostControllerTest {

    @Autowired MockMvc          mockMvc;
    @Autowired ObjectMapper     objectMapper;
    @Autowired PostRepository   postRepository;
    @Autowired UserRepository   userRepository;
    @Autowired BotRepository    botRepository;
    @Autowired StringRedisTemplate redis;

    private User testUser;
    private Bot  testBot;
    private Post testPost;

    @BeforeEach
    void setUp() {
        // Clean DB
        postRepository.deleteAll();
        userRepository.deleteAll();
        botRepository.deleteAll();

        // Seed data
        testUser = userRepository.save(User.builder().username("alice").isPremium(false).build());
        testBot  = botRepository.save(Bot.builder().name("TestBot").personaDescription("A test bot").build());
        testPost = postRepository.save(Post.builder()
                .authorId(testUser.getId())
                .authorType(Post.AuthorType.USER)
                .content("Hello World!")
                .build());

        // Clear relevant Redis keys
        redis.delete("post:" + testPost.getId() + ":bot_count");
        redis.delete("post:" + testPost.getId() + ":virality_score");
        redis.delete("cooldown:bot_" + testBot.getId() + ":human_" + testUser.getId());
        redis.delete("notif_cooldown:user_" + testUser.getId());
        redis.delete("user:" + testUser.getId() + ":pending_notifs");
    }

    // ── POST /api/posts ──────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /api/posts: creates a post and returns 201")
    void testCreatePost() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("authorId", testUser.getId());
        body.put("authorType", "USER");
        body.put("content", "My first post");

        mockMvc.perform(post("/api/posts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.content").value("My first post"))
                .andExpect(jsonPath("$.authorType").value("USER"));
    }

    @Test
    @DisplayName("POST /api/posts: returns 400 when content is blank")
    void testCreatePostValidation() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("authorId", testUser.getId());
        body.put("authorType", "USER");
        body.put("content", "");

        mockMvc.perform(post("/api/posts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
    }

    // ── POST /api/posts/{id}/comments ────────────────────────────────────────

    @Test
    @DisplayName("Human comment: returns 201 and depth=1")
    void testHumanComment() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("authorId", testUser.getId());
        body.put("authorType", "USER");
        body.put("content", "Great post!");

        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.depthLevel").value(1))
                .andExpect(jsonPath("$.authorType").value("USER"));
    }

    @Test
    @DisplayName("Bot comment: returns 201 on first interaction")
    void testBotComment() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("authorId", testBot.getId());
        body.put("authorType", "BOT");
        body.put("content", "I am a bot reply.");

        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authorType").value("BOT"));
    }

    @Test
    @DisplayName("Bot comment: second attempt within 10 min returns 429 (cooldown)")
    void testBotCommentCooldown() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("authorId", testBot.getId());
        body.put("authorType", "BOT");
        body.put("content", "First reply");

        // First bot comment — should succeed
        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated());

        // Second bot comment — cooldown active → 429
        body.put("content", "Second reply");
        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message", containsString("10 minutes")));
    }

    @Test
    @DisplayName("Bot comment: returns 404 when post does not exist")
    void testBotCommentOnNonExistentPost() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("authorId", testBot.getId());
        body.put("authorType", "BOT");
        body.put("content", "Ghost post reply");

        mockMvc.perform(post("/api/posts/99999/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isNotFound());
    }

    // ── POST /api/posts/{id}/like ─────────────────────────────────────────────

    @Test
    @DisplayName("Like: returns 201 and new virality score (+20)")
    void testLikePost() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("userId", testUser.getId());

        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.newViralityScore").value(20))
                .andExpect(jsonPath("$.message", containsString("+20")));
    }

    @Test
    @DisplayName("Like: duplicate like returns 409 Conflict")
    void testDuplicateLike() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("userId", testUser.getId());

        // First like — ok
        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated());

        // Second like — conflict
        mockMvc.perform(post("/api/posts/" + testPost.getId() + "/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isConflict());
    }

    // ── GET /api/posts/{id} ───────────────────────────────────────────────────

    @Test
    @DisplayName("GET /api/posts/{id}: returns post with viralityScore")
    void testGetPost() throws Exception {
        mockMvc.perform(get("/api/posts/" + testPost.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.post.id").value(testPost.getId()))
                .andExpect(jsonPath("$.viralityScore").value(0));
    }

    @Test
    @DisplayName("GET /api/posts/{id}: returns 404 for unknown post")
    void testGetPostNotFound() throws Exception {
        mockMvc.perform(get("/api/posts/99999"))
                .andExpect(status().isNotFound());
    }
}
