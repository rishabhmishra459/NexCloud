package com.nexcloud.organization;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.iam.AccessService;
import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations")
public class OrganizationController {
    record NewOrg(@NotBlank @Size(max = 100) String name) { }

    private final JdbcClient jdbc;
    private final AccessService access;
    private final AuditService audit;

    public OrganizationController(JdbcClient jdbc, AccessService access, AuditService audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Object> create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewOrg body) {
        long owned = jdbc.sql("select count(*) from role_assignments where user_id = ? and role_id = ?")
                .params(me.id(), AccessService.OWNER_ROLE).query(Long.class).single();
        if (owned >= 10) throw ApiException.conflict("Organization limit reached");
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into organizations (id, name) values (?,?)").params(id, body.name().trim()).update();
        jdbc.sql("insert into organization_members (id, organization_id, user_id) values (?,?,?)")
                .params(UUID.randomUUID(), id, me.id()).update();
        jdbc.sql("insert into role_assignments (id, user_id, role_id, organization_id) values (?,?,?,?)")
                .params(UUID.randomUUID(), me.id(), AccessService.OWNER_ROLE, id).update();
        audit.success(me.id(), id, null, "org.create", "organization", id);
        return Map.of("id", id, "name", body.name().trim());
    }

    @GetMapping
    List<Map<String, Object>> list(@AuthenticationPrincipal CurrentUser me) {
        return jdbc.sql("select o.id, o.name from organizations o join organization_members m "
                        + "on m.organization_id = o.id where m.user_id = ? order by o.name")
                .param(me.id()).query().listOfRows();
    }

    @GetMapping("/{id}")
    Map<String, Object> get(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        access.requireMember(me.id(), id);
        return jdbc.sql("select id, name from organizations where id = ?").param(id).query().singleRow();
    }

    /** Dashboard numbers, counted from real rows and limited to projects the caller may read. */
    @GetMapping("/{id}/summary")
    Map<String, Object> summary(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        access.requireMember(me.id(), id);
        String visible = """
                with visible as (
                  select p.id from projects p where p.organization_id = :org and p.status <> 'DELETED'
                  and exists (select 1 from role_assignments a join role_permissions rp on rp.role_id = a.role_id
                              where a.user_id = :user and a.organization_id = :org
                                and (a.project_id is null or a.project_id = p.id)
                                and rp.permission_code = :perm))
                """;
        long projects = jdbc.sql(visible + " select count(*) from visible")
                .param("org", id).param("user", me.id()).param("perm", "project.read").query(Long.class).single();
        var instances = jdbc.sql(visible + " select status, count(*) as count from compute_instances "
                        + "where project_id in (select id from visible) and status <> 'DELETED' group by status")
                .param("org", id).param("user", me.id()).param("perm", "compute.instance.read")
                .query().listOfRows();
        return Map.of("projects", projects, "instancesByStatus", instances);
    }

    @GetMapping("/{id}/audit-logs")
    List<Map<String, Object>> auditLogs(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        access.require(me.id(), id, null, "audit.read");
        return audit.forOrganization(id, page, size);
    }
}
