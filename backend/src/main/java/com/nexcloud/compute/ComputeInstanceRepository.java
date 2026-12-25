package com.nexcloud.compute;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ComputeInstanceRepository extends JpaRepository<ComputeInstance, UUID> {
    List<ComputeInstance> findByProjectIdAndStatusNotOrderByCreatedAtDesc(UUID projectId, InstanceStatus excluded);
    Optional<ComputeInstance> findByIdAndProjectId(UUID id, UUID projectId);
    long countByProjectIdAndStatusNot(UUID projectId, InstanceStatus excluded);
}
