package com.nexcloud.user;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "users")
@Getter @Setter
public class User {
    @Id private UUID id = UUID.randomUUID();
    private String email;
    private String passwordHash;
    private String displayName;
    private boolean emailVerified;
    @Version private Long version;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    @PreUpdate void touch() { updatedAt = Instant.now(); }
}
