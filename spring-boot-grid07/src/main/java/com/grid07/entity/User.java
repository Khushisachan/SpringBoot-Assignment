package com.grid07.entity;

import jakarta.persistence.*;
import lombok.*;

/**
 * Represents a human user of the platform.
 * is_premium flag is used to distinguish premium users (future feature hooks).
 */
@Entity
@Table(name = "users")   // "user" is a reserved word in PostgreSQL
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String username;

    @Column(name = "is_premium", nullable = false)
    @Builder.Default
    private boolean isPremium = false;
}
