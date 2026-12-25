package com.nexcloud.compute;

import com.nexcloud.common.ApiException;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "compute_instances")
@Getter @Setter
public class ComputeInstance {
    @Id private UUID id = UUID.randomUUID();
    private UUID projectId;
    private String name;
    private String region;
    private String machineType;
    private int cpu;
    private int memoryMb;
    private String operatingSystem;
    @Enumerated(EnumType.STRING) private InstanceStatus status = InstanceStatus.PROVISIONING;
    private String provider;
    @Version private Long version;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    public void transitionTo(InstanceStatus target) {
        if (!status.canBecome(target)) {
            throw ApiException.conflict("Cannot go from " + status + " to " + target);
        }
        status = target;
        updatedAt = Instant.now();
    }
}
