package com.nexcloud.project;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "projects")
@Getter @Setter
public class Project {
    public enum Status { ACTIVE, ARCHIVED, DELETED }

    @Id private UUID id = UUID.randomUUID();
    private UUID organizationId;
    private String slug;
    private String name;
    private String description;
    @Enumerated(EnumType.STRING) private Status status = Status.ACTIVE;
    @Version private Long version;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    @PreUpdate void touch() { updatedAt = Instant.now(); }
}
