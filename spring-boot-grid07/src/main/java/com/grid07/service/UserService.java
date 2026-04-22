package com.grid07.service;

import com.grid07.entity.Bot;
import com.grid07.entity.User;
import com.grid07.repository.BotRepository;
import com.grid07.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * CRUD helpers for Users and Bots.
 * These are convenience endpoints so testers can seed data without
 * hitting the DB directly.
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final BotRepository  botRepository;

    // ── Users ────────────────────────────────────────────────────────────────

    @Transactional
    public User createUser(String username, boolean isPremium) {
        return userRepository.save(User.builder()
                .username(username)
                .isPremium(isPremium)
                .build());
    }

    public List<User> getAllUsers() {
        return userRepository.findAll();
    }

    // ── Bots ─────────────────────────────────────────────────────────────────

    @Transactional
    public Bot createBot(String name, String personaDescription) {
        return botRepository.save(Bot.builder()
                .name(name)
                .personaDescription(personaDescription)
                .build());
    }

    public List<Bot> getAllBots() {
        return botRepository.findAll();
    }
}
