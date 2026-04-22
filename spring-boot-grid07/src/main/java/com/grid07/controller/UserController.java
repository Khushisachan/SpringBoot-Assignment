package com.grid07.controller;

import com.grid07.entity.Bot;
import com.grid07.entity.User;
import com.grid07.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Helper endpoints to create Users and Bots for testing.
 *
 *   POST /api/users       → create a user
 *   GET  /api/users       → list all users
 *   POST /api/bots        → create a bot
 *   GET  /api/bots        → list all bots
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    // ── Users ────────────────────────────────────────────────────────────────

    @PostMapping("/users")
    public ResponseEntity<User> createUser(@Valid @RequestBody CreateUserRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(userService.createUser(req.getUsername(), req.isPremium()));
    }

    @GetMapping("/users")
    public ResponseEntity<List<User>> getUsers() {
        return ResponseEntity.ok(userService.getAllUsers());
    }

    // ── Bots ─────────────────────────────────────────────────────────────────

    @PostMapping("/bots")
    public ResponseEntity<Bot> createBot(@Valid @RequestBody CreateBotRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(userService.createBot(req.getName(), req.getPersonaDescription()));
    }

    @GetMapping("/bots")
    public ResponseEntity<List<Bot>> getBots() {
        return ResponseEntity.ok(userService.getAllBots());
    }

    // ── DTOs ─────────────────────────────────────────────────────────────────

    @Data
    public static class CreateUserRequest {
        @NotBlank(message = "username is required")
        private String username;
        private boolean premium;
    }

    @Data
    public static class CreateBotRequest {
        @NotBlank(message = "name is required")
        private String name;
        private String personaDescription;
    }
}
