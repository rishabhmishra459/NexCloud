package com.nexcloud.compute;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.project.Project;
import com.nexcloud.project.ProjectService;
import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/instances")
public class ComputeController {
    enum MachineType {
        SMALL(1, 2048), MEDIUM(2, 4096), LARGE(4, 8192);
        final int cpu;
        final int memoryMb;
        MachineType(int cpu, int memoryMb) { this.cpu = cpu; this.memoryMb = memoryMb; }
    }

    private static final Set<String> REGIONS = Set.of("sim-asia-1", "sim-europe-1", "sim-us-1");
    private static final Set<String> IMAGES = Set.of("ubuntu-24.04", "debian-13", "rocky-9");

    record NewInstance(@NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?",
            message = "use lowercase letters, digits and hyphens") String name,
                       @NotNull String region, @NotNull MachineType machineType,
                       @NotNull String operatingSystem) { }
    record View(UUID id, String name, String region, String machineType, int cpu, int memoryMb,
                String operatingSystem, String status, String provider, Instant createdAt) {
        static View of(ComputeInstance i) {
            return new View(i.getId(), i.getName(), i.getRegion(), i.getMachineType(), i.getCpu(), i.getMemoryMb(),
                    i.getOperatingSystem(), i.getStatus().name(), i.getProvider(), i.getCreatedAt());
        }
    }

    private final ProjectService projects;
    private final ComputeInstanceRepository instances;
    private final ComputeProvider provider;
    private final AuditService audit;
    private final JdbcClient jdbc;

    public ComputeController(ProjectService projects, ComputeInstanceRepository instances, ComputeProvider provider,
                             AuditService audit, JdbcClient jdbc) {
        this.projects = projects;
        this.instances = instances;
        this.provider = provider;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @GetMapping
    List<View> list(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId) {
        projects.authorize(me.id(), projectId, "compute.instance.read");
        return instances.findByProjectIdAndStatusNotOrderByCreatedAtDesc(projectId, InstanceStatus.DELETED)
                .stream().map(View::of).toList();
    }

    @GetMapping("/{id}")
    View get(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId, @PathVariable UUID id) {
        projects.authorize(me.id(), projectId, "compute.instance.read");
        return View.of(find(projectId, id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public View create(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId,
                       @Valid @RequestBody NewInstance b) {
        Project project = active(projects.authorize(me.id(), projectId, "compute.instance.create"));
        if (!REGIONS.contains(b.region()) || !IMAGES.contains(b.operatingSystem())) {
            throw ApiException.badRequest("Unknown region or image");
        }
        if (instances.countByProjectIdAndStatusNot(projectId, InstanceStatus.DELETED) >= 20) {
            throw ApiException.conflict("Project instance quota (20) reached");
        }
        ComputeInstance i = new ComputeInstance();
        i.setProjectId(projectId);
        i.setName(b.name());
        i.setRegion(b.region());
        i.setMachineType(b.machineType().name());
        i.setCpu(b.machineType().cpu);
        i.setMemoryMb(b.machineType().memoryMb);
        i.setOperatingSystem(b.operatingSystem());
        i.setProvider(provider.name());
        i = instances.saveAndFlush(i);
        enqueue(i.getId(), InstanceStatus.RUNNING);
        audit.success(me.id(), project.getOrganizationId(), projectId, "compute.instance.create", "instance", i.getId());
        return View.of(i);
    }

    @PostMapping("/{id}/start")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public View start(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId, @PathVariable UUID id) {
        Project p = active(projects.authorize(me.id(), projectId, "compute.instance.update"));
        return change(me, p, id, InstanceStatus.STARTING, InstanceStatus.RUNNING, "compute.instance.start");
    }

    @PostMapping("/{id}/stop")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public View stop(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId, @PathVariable UUID id) {
        Project p = projects.authorize(me.id(), projectId, "compute.instance.update");
        return change(me, p, id, InstanceStatus.STOPPING, InstanceStatus.STOPPED, "compute.instance.stop");
    }

    @PostMapping("/{id}/restart")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public View restart(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId, @PathVariable UUID id) {
        Project p = active(projects.authorize(me.id(), projectId, "compute.instance.update"));
        return change(me, p, id, InstanceStatus.RESTARTING, InstanceStatus.RUNNING, "compute.instance.restart");
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public View delete(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID projectId, @PathVariable UUID id) {
        Project p = projects.authorize(me.id(), projectId, "compute.instance.delete");
        return change(me, p, id, InstanceStatus.DELETING, InstanceStatus.DELETED, "compute.instance.delete");
    }

    private View change(CurrentUser me, Project p, UUID id, InstanceStatus now, InstanceStatus target, String action) {
        ComputeInstance i = find(p.getId(), id);
        i.transitionTo(now);
        instances.saveAndFlush(i); // optimistic lock: of two concurrent actions, one gets 409
        enqueue(id, target);
        audit.success(me.id(), p.getOrganizationId(), p.getId(), action, "instance", id);
        return View.of(i);
    }

    private void enqueue(UUID instance, InstanceStatus target) {
        jdbc.sql("insert into async_jobs (id, instance_id, target_status, status, run_after) "
                        + "values (?,?,?,'PENDING', now() + interval '3 seconds')")
                .params(UUID.randomUUID(), instance, target.name()).update();
    }

    private ComputeInstance find(UUID projectId, UUID id) {
        return instances.findByIdAndProjectId(id, projectId)
                .filter(i -> i.getStatus() != InstanceStatus.DELETED)
                .orElseThrow(ApiException::notFound);
    }

    private static Project active(Project p) {
        if (p.getStatus() != Project.Status.ACTIVE) throw ApiException.conflict("Project is archived");
        return p;
    }
}
