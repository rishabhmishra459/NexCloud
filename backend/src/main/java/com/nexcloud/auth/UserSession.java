package com.nexcloud.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "user_sessions")
@Getter @Setter
public class UserSession {
    @Id private UUID id = UUID.randomUUID();
    private UUID userId;
    private String userAgent;
    private String ipAddress;
    private Instant createdAt = Instant.now();
    private Instant lastSeenAt = Instant.now();
    private Instant expiresAt;
    private Instant revokedAt;
}
