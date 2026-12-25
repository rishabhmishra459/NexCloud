package com.nexcloud.platform;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.common.Tokens;
import com.nexcloud.iam.AccessService;
import com.nexcloud.project.Project;
import com.nexcloud.project.ProjectService;
import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Simulated cloud infrastructure control plane (compute templates/images, K8s, storage, networking, databases). */
@RestController
@RequestMapping("/api/v1")
public class PlatformController {
    private static final Set<String> REGIONS = Set.of("sim-asia-1", "sim-europe-1", "sim-us-1");
    private static final Map<String, int[]> MACHINE_SPECS = Map.of(
            "SMALL", new int[]{1, 2048},
            "MEDIUM", new int[]{2, 4096},
            "LARGE", new int[]{4, 8192});
    private static final Set<String> BUILTIN_IMAGES = Set.of("ubuntu-24.04", "debian-13", "rocky-9");
    private static final Set<String> K8S_VERSIONS = Set.of("1.31", "1.30", "1.29");

    private final JdbcClient jdbc;
    private final AccessService access;
    private final ProjectService projects;
    private final AuditService audit;

    public PlatformController(JdbcClient jdbc, AccessService access, ProjectService projects, AuditService audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.projects = projects;
        this.audit = audit;
    }

    private Project activeProject(UUID user, UUID projectId, String perm) {
        Project p = projects.authorize(user, projectId, perm);
        if (p.getStatus() != Project.Status.ACTIVE) throw ApiException.conflict("Project is archived");
        return p;
    }

    private String visibleProjectsCte() {
        return """
                with visible as (
                  select p.id from projects p where p.organization_id = :org and p.status <> 'DELETED'
                  and exists (select 1 from role_assignments a join role_permissions rp on rp.role_id = a.role_id
                              where a.user_id = :user and a.organization_id = :org
                                and (a.project_id is null or a.project_id = p.id)
                                and rp.permission_code = :perm))
                """;
    }

    private UUID projectOrg(UUID projectId) {
        return jdbc.sql("select organization_id from projects where id = ? and status <> 'DELETED'")
                .param(projectId).query(UUID.class).optional().orElseThrow(ApiException::notFound);
    }

    private void checkRegion(String region) {
        if (!REGIONS.contains(region)) throw ApiException.badRequest("Unknown region");
    }

    private void checkCidr(String cidr) {
        if (!cidr.matches("^\\d{1,3}(\\.\\d{1,3}){3}/\\d{1,2}$")) {
            throw ApiException.badRequest("Enter a valid IPv4 CIDR (for example 10.0.0.0/16)");
        }
    }

    // ---- Compute: cross-project instances, templates, images ----

    @GetMapping("/compute/instances")
    List<Map<String, Object>> allInstances(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select i.id, i.project_id as "projectId", p.name as "projectName", i.name, i.region,
                               i.machine_type as "machineType", i.cpu, i.memory_mb as "memoryMb",
                               i.operating_system as "operatingSystem", i.status, i.provider,
                               i.created_at as "createdAt"
                        from compute_instances i join projects p on p.id = i.project_id
                        where i.project_id in (select id from visible) and i.status <> 'DELETED'
                        order by i.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "compute.instance.read")
                .query().listOfRows();
    }

    record NewTemplate(@NotNull UUID organizationId,
                       @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                       @Size(max = 300) String description,
                       @NotBlank String region,
                       @NotBlank String machineType,
                       @NotBlank String operatingSystem) { }

    @GetMapping("/compute/templates")
    List<Map<String, Object>> templates(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql("""
                        select id, name, description, region, machine_type as "machineType", cpu,
                               memory_mb as "memoryMb", operating_system as "operatingSystem",
                               created_at as "createdAt"
                        from instance_templates where organization_id = ? order by created_at desc""")
                .param(organizationId).query().listOfRows();
    }

    @PostMapping("/compute/templates")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createTemplate(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewTemplate b) {
        access.require(me.id(), b.organizationId(), null, "compute.instance.create");
        checkRegion(b.region());
        int[] spec = MACHINE_SPECS.get(b.machineType());
        if (spec == null) throw ApiException.badRequest("Invalid machine type");
        if (!BUILTIN_IMAGES.contains(b.operatingSystem())) throw ApiException.badRequest("Unknown OS image");
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into instance_templates (id, organization_id, name, description, region,
                            machine_type, cpu, memory_mb, operating_system, created_by)
                        values (?,?,?,?,?,?,?,?,?,?)""")
                .params(id, b.organizationId(), b.name(), b.description(), b.region(),
                        b.machineType(), spec[0], spec[1], b.operatingSystem(), me.id()).update();
        audit.success(me.id(), b.organizationId(), null, "compute.template.create", "template", id);
        return Map.of("id", id);
    }

    @DeleteMapping("/compute/templates/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteTemplate(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                        @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "compute.instance.delete");
        if (jdbc.sql("delete from instance_templates where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "compute.template.delete", "template", id);
    }

    record NewImage(@NotNull UUID organizationId,
                    @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                    @NotBlank @Size(max = 32) String osFamily,
                    @NotBlank @Size(max = 32) String version,
                    @Min(1) @Max(2000) int sizeGb,
                    @Size(max = 300) String description) { }

    @GetMapping("/compute/images")
    Map<String, Object> images(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        var builtIn = List.of(
                Map.of("id", "ubuntu-24.04", "name", "ubuntu-24.04", "osFamily", "Ubuntu", "version", "24.04 LTS",
                        "sizeGb", 20, "status", "READY", "builtIn", true),
                Map.of("id", "debian-13", "name", "debian-13", "osFamily", "Debian", "version", "13 (Trixie)",
                        "sizeGb", 16, "status", "READY", "builtIn", true),
                Map.of("id", "rocky-9", "name", "rocky-9", "osFamily", "Rocky Linux", "version", "9.5",
                        "sizeGb", 25, "status", "READY", "builtIn", true));
        var custom = jdbc.sql("""
                        select id, name, os_family as "osFamily", version, size_gb as "sizeGb", status,
                               description, false as "builtIn", created_at as "createdAt"
                        from custom_images where organization_id = ? order by created_at desc""")
                .param(organizationId).query().listOfRows();
        return Map.of("builtIn", builtIn, "custom", custom);
    }

    @PostMapping("/compute/images")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createImage(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewImage b) {
        access.require(me.id(), b.organizationId(), null, "compute.instance.create");
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into custom_images (id, organization_id, name, os_family, version, size_gb, description)
                        values (?,?,?,?,?,?,?)""")
                .params(id, b.organizationId(), b.name(), b.osFamily().trim(), b.version().trim(),
                        b.sizeGb(), b.description()).update();
        audit.success(me.id(), b.organizationId(), null, "compute.image.create", "image", id);
        return Map.of("id", id);
    }

    @DeleteMapping("/compute/images/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteImage(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                     @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "compute.instance.delete");
        if (jdbc.sql("delete from custom_images where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "compute.image.delete", "image", id);
    }

    // ---- Kubernetes: clusters & workloads ----

    record NewCluster(@NotNull UUID projectId,
                      @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                      @NotBlank String region,
                      @NotBlank String version,
                      @Min(1) @Max(50) int nodeCount,
                      @NotBlank String nodeType) { }
    record PatchCluster(@Min(1) @Max(50) Integer nodeCount, String status) { }

    @GetMapping("/k8s/clusters")
    List<Map<String, Object>> clusters(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select c.id, c.project_id as "projectId", p.name as "projectName", c.name, c.region,
                               c.version, c.node_count as "nodeCount", c.node_type as "nodeType", c.status,
                               c.endpoint, c.created_at as "createdAt",
                               (select count(*) from k8s_workloads w where w.cluster_id = c.id) as "workloadCount"
                        from k8s_clusters c join projects p on p.id = c.project_id
                        where c.project_id in (select id from visible)
                        order by c.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "k8s.read")
                .query().listOfRows();
    }

    @PostMapping("/k8s/clusters")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createCluster(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewCluster b) {
        Project p = activeProject(me.id(), b.projectId(), "k8s.manage");
        checkRegion(b.region());
        if (!K8S_VERSIONS.contains(b.version()) || !MACHINE_SPECS.containsKey(b.nodeType())) {
            throw ApiException.badRequest("Invalid Kubernetes version or node type");
        }
        UUID id = UUID.randomUUID();
        String endpoint = "https://" + b.name() + "." + b.region() + ".sim.nexcloud.local:6443";
        jdbc.sql("""
                        insert into k8s_clusters (id, project_id, name, region, version, node_count, node_type, endpoint)
                        values (?,?,?,?,?,?,?,?)""")
                .params(id, b.projectId(), b.name(), b.region(), b.version(), b.nodeCount(), b.nodeType(), endpoint)
                .update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "k8s.cluster.create", "cluster", id);
        return Map.of("id", id, "endpoint", endpoint);
    }

    @PatchMapping("/k8s/clusters/{id}")
    @Transactional
    void patchCluster(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                      @Valid @RequestBody PatchCluster b) {
        UUID projectId = jdbc.sql("select project_id from k8s_clusters where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "k8s.manage");
        if (b.nodeCount() != null) {
            jdbc.sql("update k8s_clusters set node_count = ? where id = ?").params(b.nodeCount(), id).update();
        }
        if (b.status() != null && Set.of("RUNNING", "STOPPED").contains(b.status())) {
            jdbc.sql("update k8s_clusters set status = ? where id = ?").params(b.status(), id).update();
        }
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "k8s.cluster.update", "cluster", id);
    }

    @DeleteMapping("/k8s/clusters/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteCluster(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("select project_id from k8s_clusters where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "k8s.manage");
        jdbc.sql("delete from k8s_clusters where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "k8s.cluster.delete", "cluster", id);
    }

    record NewWorkload(@NotNull UUID clusterId,
                       @NotBlank @Pattern(regexp = "[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?") String namespace,
                       @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                       @NotBlank String kind,
                       @NotBlank @Size(max = 200) String image,
                       @Min(0) @Max(100) int replicas) { }
    record PatchWorkload(@Min(0) @Max(100) Integer replicas, String status) { }

    @GetMapping("/k8s/workloads")
    List<Map<String, Object>> workloads(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select w.id, w.cluster_id as "clusterId", c.name as "clusterName", w.namespace, w.name,
                               w.kind, w.image, w.replicas, w.status, w.created_at as "createdAt"
                        from k8s_workloads w join k8s_clusters c on c.id = w.cluster_id
                        where c.project_id in (select id from visible)
                        order by w.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "k8s.read")
                .query().listOfRows();
    }

    @PostMapping("/k8s/workloads")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createWorkload(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewWorkload b) {
        UUID projectId = jdbc.sql("select project_id from k8s_clusters where id = ?")
                .param(b.clusterId()).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = activeProject(me.id(), projectId, "k8s.manage");
        if (!Set.of("Deployment", "StatefulSet", "DaemonSet", "Job").contains(b.kind())) {
            throw ApiException.badRequest("Invalid workload kind");
        }
        UUID id = UUID.randomUUID();
        String status = b.replicas() == 0 ? "PAUSED" : "HEALTHY";
        jdbc.sql("""
                        insert into k8s_workloads (id, cluster_id, namespace, name, kind, image, replicas, status)
                        values (?,?,?,?,?,?,?,?)""")
                .params(id, b.clusterId(), b.namespace(), b.name(), b.kind(), b.image().trim(), b.replicas(), status)
                .update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "k8s.workload.create", "workload", id);
        return Map.of("id", id);
    }

    @PatchMapping("/k8s/workloads/{id}")
    @Transactional
    void patchWorkload(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                       @Valid @RequestBody PatchWorkload b) {
        UUID projectId = jdbc.sql("""
                        select c.project_id from k8s_workloads w join k8s_clusters c on c.id = w.cluster_id
                        where w.id = ?""").param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "k8s.manage");
        if (b.replicas() != null) {
            jdbc.sql("update k8s_workloads set replicas = ?, status = ? where id = ?")
                    .params(b.replicas(), b.replicas() == 0 ? "PAUSED" : "HEALTHY", id).update();
        }
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "k8s.workload.update", "workload", id);
    }

    @DeleteMapping("/k8s/workloads/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteWorkload(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("""
                        select c.project_id from k8s_workloads w join k8s_clusters c on c.id = w.cluster_id
                        where w.id = ?""").param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "k8s.manage");
        jdbc.sql("delete from k8s_workloads where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "k8s.workload.delete", "workload", id);
    }

    // ---- Storage: buckets & objects ----

    record NewBucket(@NotNull UUID projectId,
                     @NotBlank @Pattern(regexp = "[a-z0-9]([a-z0-9-]{1,61}[a-z0-9])?") String name,
                     @NotBlank String region,
                     @NotBlank String storageClass,
                     boolean versioning,
                     boolean publicAccess) { }
    record PatchBucket(Boolean versioning, Boolean publicAccess) { }

    @GetMapping("/storage/buckets")
    List<Map<String, Object>> buckets(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select b.id, b.project_id as "projectId", p.name as "projectName", b.name, b.region,
                               b.storage_class as "storageClass", b.versioning, b.public_access as "publicAccess",
                               b.created_at as "createdAt",
                               coalesce((select count(*) from storage_objects o where o.bucket_id = b.id), 0) as "objectCount",
                               coalesce((select sum(o.size_bytes) from storage_objects o where o.bucket_id = b.id), 0) as "totalBytes"
                        from storage_buckets b join projects p on p.id = b.project_id
                        where b.project_id in (select id from visible)
                        order by b.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "storage.bucket.read")
                .query().listOfRows();
    }

    @PostMapping("/storage/buckets")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createBucket(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewBucket b) {
        Project p = activeProject(me.id(), b.projectId(), "storage.bucket.create");
        checkRegion(b.region());
        if (!Set.of("STANDARD", "NEARLINE", "COLDLINE").contains(b.storageClass())) {
            throw ApiException.badRequest("Invalid storage class");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into storage_buckets (id, project_id, name, region, storage_class, versioning, public_access)
                        values (?,?,?,?,?,?,?)""")
                .params(id, b.projectId(), b.name(), b.region(), b.storageClass(), b.versioning(), b.publicAccess())
                .update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "storage.bucket.create", "bucket", id);
        return Map.of("id", id);
    }

    @PatchMapping("/storage/buckets/{id}")
    @Transactional
    void patchBucket(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                     @Valid @RequestBody PatchBucket b) {
        UUID projectId = jdbc.sql("select project_id from storage_buckets where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "storage.bucket.create");
        if (b.versioning() != null) {
            jdbc.sql("update storage_buckets set versioning = ? where id = ?").params(b.versioning(), id).update();
        }
        if (b.publicAccess() != null) {
            jdbc.sql("update storage_buckets set public_access = ? where id = ?").params(b.publicAccess(), id).update();
        }
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "storage.bucket.update", "bucket", id);
    }

    @DeleteMapping("/storage/buckets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteBucket(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("select project_id from storage_buckets where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "storage.bucket.create");
        jdbc.sql("delete from storage_buckets where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "storage.bucket.delete", "bucket", id);
    }

    record NewObject(@NotNull UUID bucketId,
                     @NotBlank @Size(max = 255) String objectKey,
                     @NotBlank @Size(max = 100) String contentType,
                     @Size(max = 65536) String content) { }

    @GetMapping("/storage/objects")
    List<Map<String, Object>> objects(@AuthenticationPrincipal CurrentUser me,
                                      @RequestParam UUID organizationId,
                                      @RequestParam(required = false) UUID bucketId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select o.id, o.bucket_id as "bucketId", b.name as "bucketName", o.object_key as "objectKey",
                               o.content_type as "contentType", o.size_bytes as "sizeBytes",
                               o.content_preview as "contentPreview", o.etag, o.created_at as "createdAt"
                        from storage_objects o join storage_buckets b on b.id = o.bucket_id
                        where b.project_id in (select id from visible)
                          and (cast(:bucket as uuid) is null or o.bucket_id = cast(:bucket as uuid))
                        order by o.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "storage.object.read")
                .param("bucket", bucketId).query().listOfRows();
    }

    @PostMapping("/storage/objects")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createObject(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewObject b) {
        UUID projectId = jdbc.sql("select project_id from storage_buckets where id = ?")
                .param(b.bucketId()).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = activeProject(me.id(), projectId, "storage.object.write");
        String body = b.content() == null ? "" : b.content();
        long size = body.getBytes(StandardCharsets.UTF_8).length;
        String etag = Tokens.sha256(body).substring(0, 16);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into storage_objects (id, bucket_id, object_key, content_type, size_bytes, content_preview, etag)
                        values (?,?,?,?,?,?,?)""")
                .params(id, b.bucketId(), b.objectKey().trim(), b.contentType().trim(), size, body, etag).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "storage.object.write", "object", id);
        return Map.of("id", id, "etag", etag, "sizeBytes", size);
    }

    @DeleteMapping("/storage/objects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteObject(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("""
                        select b.project_id from storage_objects o join storage_buckets b on b.id = o.bucket_id
                        where o.id = ?""").param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "storage.object.write");
        jdbc.sql("delete from storage_objects where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "storage.object.delete", "object", id);
    }

    // ---- Networking: VPCs, subnets, firewall rules, load balancers ----

    record NewNetwork(@NotNull UUID projectId,
                      @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                      @NotBlank String cidr,
                      @NotBlank String region,
                      @NotBlank String routingMode) { }

    @GetMapping("/networking/networks")
    List<Map<String, Object>> networks(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select n.id, n.project_id as "projectId", p.name as "projectName", n.name, n.cidr, n.region,
                               n.routing_mode as "routingMode", n.created_at as "createdAt",
                               (select count(*) from subnets s where s.network_id = n.id) as "subnetCount",
                               (select count(*) from firewall_rules f where f.network_id = n.id) as "ruleCount"
                        from virtual_networks n join projects p on p.id = n.project_id
                        where n.project_id in (select id from visible)
                        order by n.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "network.read")
                .query().listOfRows();
    }

    @PostMapping("/networking/networks")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createNetwork(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewNetwork b) {
        Project p = activeProject(me.id(), b.projectId(), "network.manage");
        checkRegion(b.region());
        checkCidr(b.cidr());
        if (!Set.of("REGIONAL", "GLOBAL").contains(b.routingMode())) {
            throw ApiException.badRequest("Invalid routing mode");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into virtual_networks (id, project_id, name, cidr, region, routing_mode)
                        values (?,?,?,?,?,?)""")
                .params(id, b.projectId(), b.name(), b.cidr(), b.region(), b.routingMode()).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.vpc.create", "network", id);
        return Map.of("id", id);
    }

    @DeleteMapping("/networking/networks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteNetwork(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("select project_id from virtual_networks where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "network.manage");
        jdbc.sql("delete from virtual_networks where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.vpc.delete", "network", id);
    }

    record NewSubnet(@NotNull UUID networkId,
                     @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                     @NotBlank String cidr,
                     @NotBlank String region,
                     boolean privateAccess) { }

    @GetMapping("/networking/subnets")
    List<Map<String, Object>> subnets(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select s.id, s.network_id as "networkId", n.name as "networkName", s.name, s.cidr, s.region,
                               s.private_access as "privateAccess", s.created_at as "createdAt"
                        from subnets s join virtual_networks n on n.id = s.network_id
                        where n.project_id in (select id from visible)
                        order by s.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "network.read")
                .query().listOfRows();
    }

    @PostMapping("/networking/subnets")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createSubnet(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewSubnet b) {
        UUID projectId = jdbc.sql("select project_id from virtual_networks where id = ?")
                .param(b.networkId()).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = activeProject(me.id(), projectId, "network.manage");
        checkRegion(b.region());
        checkCidr(b.cidr());
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into subnets (id, network_id, name, cidr, region, private_access) values (?,?,?,?,?,?)")
                .params(id, b.networkId(), b.name(), b.cidr(), b.region(), b.privateAccess()).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.subnet.create", "subnet", id);
        return Map.of("id", id);
    }

    @DeleteMapping("/networking/subnets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteSubnet(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("""
                        select n.project_id from subnets s join virtual_networks n on n.id = s.network_id
                        where s.id = ?""").param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "network.manage");
        jdbc.sql("delete from subnets where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.subnet.delete", "subnet", id);
    }

    record NewFirewallRule(@NotNull UUID networkId,
                           @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                           @NotBlank String direction,
                           @NotBlank String action,
                           @NotBlank String protocol,
                           @NotBlank @Size(max = 32) String portRange,
                           @NotBlank String sourceCidr,
                           @Min(0) @Max(65535) int priority) { }
    record PatchFirewallRule(Boolean enabled) { }

    @GetMapping("/networking/firewall-rules")
    List<Map<String, Object>> firewallRules(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select f.id, f.network_id as "networkId", n.name as "networkName", f.name, f.direction,
                               f.action, f.protocol, f.port_range as "portRange", f.source_cidr as "sourceCidr",
                               f.priority, f.enabled, f.created_at as "createdAt"
                        from firewall_rules f join virtual_networks n on n.id = f.network_id
                        where n.project_id in (select id from visible)
                        order by f.priority asc, f.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "network.read")
                .query().listOfRows();
    }

    @PostMapping("/networking/firewall-rules")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createFirewallRule(@AuthenticationPrincipal CurrentUser me,
                                           @Valid @RequestBody NewFirewallRule b) {
        UUID projectId = jdbc.sql("select project_id from virtual_networks where id = ?")
                .param(b.networkId()).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = activeProject(me.id(), projectId, "network.manage");
        if (!Set.of("INGRESS", "EGRESS").contains(b.direction())
                || !Set.of("ALLOW", "DENY").contains(b.action())
                || !Set.of("TCP", "UDP", "ICMP", "ALL").contains(b.protocol())) {
            throw ApiException.badRequest("Invalid direction, action or protocol");
        }
        checkCidr(b.sourceCidr());
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into firewall_rules (id, network_id, name, direction, action, protocol,
                            port_range, source_cidr, priority)
                        values (?,?,?,?,?,?,?,?,?)""")
                .params(id, b.networkId(), b.name(), b.direction(), b.action(), b.protocol(),
                        b.portRange().trim(), b.sourceCidr(), b.priority()).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.firewall.create", "firewall_rule", id);
        return Map.of("id", id);
    }

    @PatchMapping("/networking/firewall-rules/{id}")
    @Transactional
    void patchFirewallRule(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                           @Valid @RequestBody PatchFirewallRule b) {
        UUID projectId = jdbc.sql("""
                        select n.project_id from firewall_rules f join virtual_networks n on n.id = f.network_id
                        where f.id = ?""").param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "network.manage");
        if (b.enabled() != null) {
            jdbc.sql("update firewall_rules set enabled = ? where id = ?").params(b.enabled(), id).update();
        }
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.firewall.update", "firewall_rule", id);
    }

    @DeleteMapping("/networking/firewall-rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteFirewallRule(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("""
                        select n.project_id from firewall_rules f join virtual_networks n on n.id = f.network_id
                        where f.id = ?""").param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "network.manage");
        jdbc.sql("delete from firewall_rules where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.firewall.delete", "firewall_rule", id);
    }

    record NewLb(@NotNull UUID projectId, UUID networkId,
                 @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                 @NotBlank String protocol, @Min(1) @Max(65535) int port,
                 @NotBlank @Size(max = 100) String targetPool) { }
    record PatchLb(String status) { }

    @GetMapping("/networking/load-balancers")
    List<Map<String, Object>> loadBalancers(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select l.id, l.project_id as "projectId", p.name as "projectName", l.network_id as "networkId",
                               n.name as "networkName", l.name, l.protocol, l.port, l.target_pool as "targetPool",
                               l.ip_address as "ipAddress", l.status, l.created_at as "createdAt"
                        from load_balancers l
                        join projects p on p.id = l.project_id
                        left join virtual_networks n on n.id = l.network_id
                        where l.project_id in (select id from visible)
                        order by l.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "network.read")
                .query().listOfRows();
    }

    @PostMapping("/networking/load-balancers")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createLb(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewLb b) {
        Project p = activeProject(me.id(), b.projectId(), "network.manage");
        if (!Set.of("HTTP", "HTTPS", "TCP").contains(b.protocol())) {
            throw ApiException.badRequest("Invalid protocol");
        }
        UUID id = UUID.randomUUID();
        // RFC 5737 documentation IP range for simulated addresses
        String ip = "203.0.113." + (10 + (Math.abs(id.hashCode()) % 240));
        jdbc.sql("""
                        insert into load_balancers (id, project_id, network_id, name, protocol, port, target_pool, ip_address)
                        values (?,?,?,?,?,?,?,?)""")
                .params(id, b.projectId(), b.networkId(), b.name(), b.protocol(), b.port(), b.targetPool().trim(), ip)
                .update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.lb.create", "load_balancer", id);
        return Map.of("id", id, "ipAddress", ip);
    }

    @PatchMapping("/networking/load-balancers/{id}")
    @Transactional
    void patchLb(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id, @Valid @RequestBody PatchLb b) {
        UUID projectId = jdbc.sql("select project_id from load_balancers where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "network.manage");
        if (b.status() != null && Set.of("ACTIVE", "DRAINING").contains(b.status())) {
            jdbc.sql("update load_balancers set status = ? where id = ?").params(b.status(), id).update();
        }
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.lb.update", "load_balancer", id);
    }

    @DeleteMapping("/networking/load-balancers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteLb(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("select project_id from load_balancers where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "network.manage");
        jdbc.sql("delete from load_balancers where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "network.lb.delete", "load_balancer", id);
    }

    // ---- Databases ----

    record NewDatabase(@NotNull UUID projectId,
                       @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                       @NotBlank String engine,
                       @NotBlank String tier,
                       @NotBlank String region,
                       @Min(10) @Max(10000) int storageGb) { }
    record PatchDatabase(String status) { }

    @GetMapping("/databases")
    List<Map<String, Object>> databases(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        return jdbc.sql(visibleProjectsCte() + """
                        select d.id, d.project_id as "projectId", p.name as "projectName", d.name, d.engine, d.tier,
                               d.region, d.storage_gb as "storageGb", d.status, d.endpoint, d.created_at as "createdAt"
                        from database_instances d join projects p on p.id = d.project_id
                        where d.project_id in (select id from visible)
                        order by d.created_at desc""")
                .param("org", organizationId).param("user", me.id()).param("perm", "database.read")
                .query().listOfRows();
    }

    @PostMapping("/databases")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createDatabase(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewDatabase b) {
        Project p = activeProject(me.id(), b.projectId(), "database.manage");
        checkRegion(b.region());
        if (!Set.of("PostgreSQL 16", "MySQL 8.4", "Redis 7").contains(b.engine())
                || !Set.of("db-small", "db-medium", "db-large").contains(b.tier())) {
            throw ApiException.badRequest("Invalid engine or tier");
        }
        int port = b.engine().startsWith("PostgreSQL") ? 5432 : b.engine().startsWith("MySQL") ? 3306 : 6379;
        String endpoint = b.name() + "." + b.region() + ".db.sim.nexcloud.local:" + port;
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into database_instances (id, project_id, name, engine, tier, region, storage_gb, endpoint)
                        values (?,?,?,?,?,?,?,?)""")
                .params(id, b.projectId(), b.name(), b.engine(), b.tier(), b.region(), b.storageGb(), endpoint).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "database.create", "database", id);
        return Map.of("id", id, "endpoint", endpoint);
    }

    @PatchMapping("/databases/{id}")
    @Transactional
    void patchDatabase(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                       @Valid @RequestBody PatchDatabase b) {
        UUID projectId = jdbc.sql("select project_id from database_instances where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "database.manage");
        if (b.status() != null && Set.of("RUNNING", "STOPPED").contains(b.status())) {
            jdbc.sql("update database_instances set status = ? where id = ?").params(b.status(), id).update();
        }
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "database.update", "database", id);
    }

    @DeleteMapping("/databases/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteDatabase(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        UUID projectId = jdbc.sql("select project_id from database_instances where id = ?")
                .param(id).query(UUID.class).optional().orElseThrow(ApiException::notFound);
        Project p = projects.authorize(me.id(), projectId, "database.manage");
        jdbc.sql("delete from database_instances where id = ?").param(id).update();
        audit.success(me.id(), p.getOrganizationId(), p.getId(), "database.delete", "database", id);
    }

    @SuppressWarnings("unused")
    private UUID unusedOrg(UUID projectId) { return projectOrg(projectId); }
}
