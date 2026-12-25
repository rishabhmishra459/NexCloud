package com.nexcloud.compute;

import com.nexcloud.compute.ComputeProvider.Operation;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Database-backed job queue. SKIP LOCKED lets several application nodes share it safely. */
@Component
public class JobWorker {
    private final JdbcClient jdbc;
    private final ComputeInstanceRepository instances;
    private final ComputeProvider provider;

    public JobWorker(JdbcClient jdbc, ComputeInstanceRepository instances, ComputeProvider provider) {
        this.jdbc = jdbc;
        this.instances = instances;
        this.provider = provider;
    }

    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void run() {
        var jobs = jdbc.sql("select id, instance_id, target_status from async_jobs "
                        + "where status = 'PENDING' and run_after <= now() for update skip locked limit 20")
                .query().listOfRows();
        for (Map<String, Object> job : jobs) {
            ComputeInstance i = instances.findById((UUID) job.get("instance_id")).orElseThrow();
            InstanceStatus target = InstanceStatus.valueOf((String) job.get("target_status"));
            String result = "DONE";
            try {
                provider.execute(operationFor(i.getStatus()), i);
                i.transitionTo(target);
            } catch (RuntimeException e) {
                result = "FAILED";
                if (i.getStatus().canBecome(InstanceStatus.ERROR)) i.transitionTo(InstanceStatus.ERROR);
            }
            jdbc.sql("update async_jobs set status = ? where id = ?").params(result, job.get("id")).update();
        }
    }

    private static Operation operationFor(InstanceStatus status) {
        return switch (status) {
            case PROVISIONING -> Operation.PROVISION;
            case STARTING -> Operation.START;
            case STOPPING -> Operation.STOP;
            case RESTARTING -> Operation.RESTART;
            case DELETING -> Operation.DELETE;
            default -> throw new IllegalStateException("No pending operation for " + status);
        };
    }
}
