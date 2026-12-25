package com.nexcloud.iam;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.common.AppProperties;
import com.nexcloud.common.Tokens;
import com.nexcloud.notification.Mailer.Mail;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class IamService {
    private final JdbcClient jdbc;
    private final AccessService access;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final AppProperties props;

    public IamService(JdbcClient jdbc, AccessService access, AuditService audit,
                      ApplicationEventPublisher events, AppProperties props) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.events = events;
        this.props = props;
    }

    public List<Map<String, Object>> roles(UUID user, UUID org) {
        access.require(user, org, null, "iam.role.read");
        return jdbc.sql("""
                        select r.id, r.name, r.organization_id is null as "builtIn",
                               string_agg(rp.permission_code, ',' order by rp.permission_code) as permissions
                        from roles r join role_permissions rp on rp.role_id = r.id
                        where r.organization_id is null or r.organization_id = ?
                        group by r.id order by r.name""")
                .param(org).query().listOfRows();
    }

    public UUID createRole(UUID user, UUID org, String name, Set<String> permissions) {
        access.require(user, org, null, "iam.role.create");
        if (!AccessPolicy.canGrant(access.permissions(user, org, null), permissions)) throw ApiException.forbidden();
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into roles (id, organization_id, name) values (?,?,?)").params(id, org, name.trim()).update();
        permissions.forEach(p -> jdbc.sql("insert into role_permissions values (?,?)").params(id, p).update());
        audit.success(user, org, null, "iam.role.create", "role", id);
        return id;
    }

    public List<Map<String, Object>> members(UUID user, UUID org) {
        access.require(user, org, null, "iam.user.read");
        return jdbc.sql("""
                        select u.id as "userId", u.email, u.display_name as "displayName", a.id as "assignmentId",
                               r.name as role, p.name as project
                        from organization_members m
                        join users u on u.id = m.user_id
                        left join role_assignments a on a.user_id = m.user_id and a.organization_id = m.organization_id
                        left join roles r on r.id = a.role_id
                        left join projects p on p.id = a.project_id
                        where m.organization_id = ? order by u.email, r.name""")
                .param(org).query().listOfRows();
    }

    public void assign(UUID actor, UUID org, UUID project, UUID target, UUID role) {
        requireProjectInOrg(project, org);
        access.require(actor, org, project, "iam.role.assign");
        access.requireCanGrant(actor, org, project, role);
        if (!access.isMember(target, org)) throw ApiException.badRequest("Invite this user to the organization first");
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into role_assignments (id, user_id, role_id, organization_id, project_id) values (?,?,?,?,?)")
                .params(id, target, role, org, project).update();
        audit.success(actor, org, project, "iam.role.assign", "role_assignment", id);
    }

    public void unassign(UUID actor, UUID org, UUID assignment) {
        access.requireMember(actor, org);
        lock(org);
        Map<String, Object> row = jdbc.sql("select role_id, project_id from role_assignments "
                        + "where id = ? and organization_id = ?")
                .params(assignment, org).query().listOfRows().stream().findFirst().orElseThrow(ApiException::notFound);
        UUID role = (UUID) row.get("role_id");
        UUID project = (UUID) row.get("project_id");
        access.require(actor, org, project, "iam.role.assign");
        access.requireCanGrant(actor, org, project, role);
        jdbc.sql("delete from role_assignments where id = ?").param(assignment).update();
        requireAnOwner(org);
        audit.success(actor, org, project, "iam.role.unassign", "role_assignment", assignment);
    }

    public void removeMember(UUID actor, UUID org, UUID target) {
        access.require(actor, org, null, "iam.role.assign");
        lock(org);
        jdbc.sql("select role_id from role_assignments where user_id = ? and organization_id = ?")
                .params(target, org).query(UUID.class).list()
                .forEach(role -> access.requireCanGrant(actor, org, null, role));
        if (jdbc.sql("delete from organization_members where user_id = ? and organization_id = ?")
                .params(target, org).update() == 0) throw ApiException.notFound();
        requireAnOwner(org);
        audit.success(actor, org, null, "org.member.remove", "user", target);
    }

    public void invite(UUID actor, UUID org, UUID project, String email, UUID role) {
        requireProjectInOrg(project, org);
        access.require(actor, org, project, "iam.user.invite");
        access.requireCanGrant(actor, org, project, role);
        String token = Tokens.random();
        UUID id = UUID.randomUUID();
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        jdbc.sql("insert into invitations (id, organization_id, project_id, email, role_id, token_hash, invited_by, "
                        + "expires_at) values (?,?,?,?,?,?,?, now() + interval '72 hours')")
                .params(id, org, project, normalized, role, Tokens.sha256(token), actor).update();
        events.publishEvent(new Mail(normalized, "You are invited to NexCloud",
                "Sign in (or register with this address), then open: "
                        + props.publicUrl() + "/accept-invite#token=" + token));
        audit.success(actor, org, project, "org.member.invite", "invitation", id);
    }

    public void accept(UUID user, String token) {
        Map<String, Object> inv = jdbc.sql("""
                        update invitations set used_at = now()
                        where token_hash = ? and used_at is null and expires_at > now()
                          and email = (select lower(email) from users where id = ?)
                        returning id, organization_id, project_id, role_id, invited_by""")
                .params(Tokens.sha256(token), user).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> ApiException.badRequest("This invitation is invalid, expired or for another address"));
        UUID org = (UUID) inv.get("organization_id");
        UUID project = (UUID) inv.get("project_id");
        UUID role = (UUID) inv.get("role_id");
        // The inviter may have lost their rights since sending it.
        access.requireCanGrant((UUID) inv.get("invited_by"), org, project, role);
        jdbc.sql("insert into organization_members (id, organization_id, user_id) values (?,?,?) on conflict do nothing")
                .params(UUID.randomUUID(), org, user).update();
        jdbc.sql("insert into role_assignments (id, user_id, role_id, organization_id, project_id) "
                        + "values (?,?,?,?,?) on conflict do nothing")
                .params(UUID.randomUUID(), user, role, org, project).update();
        audit.success(user, org, project, "org.member.join", "invitation", (UUID) inv.get("id"));
    }

    private void requireProjectInOrg(UUID project, UUID org) {
        if (project != null && jdbc.sql("select count(*) from projects where id = ? and organization_id = ? "
                        + "and status <> 'DELETED'")
                .params(project, org).query(Long.class).single() == 0) throw ApiException.notFound();
    }

    /** Serializes changes that could remove the last owner. */
    private void lock(UUID org) {
        jdbc.sql("select id from organizations where id = ? for update").param(org).query(UUID.class).optional();
    }

    private void requireAnOwner(UUID org) {
        long owners = jdbc.sql("select count(*) from role_assignments where organization_id = ? and role_id = ? "
                        + "and project_id is null")
                .params(org, AccessService.OWNER_ROLE).query(Long.class).single();
        if (owners == 0) throw ApiException.conflict("An organization must keep at least one owner");
    }
}
