package com.nexcloud.iam;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AccessService {
    public static final UUID OWNER_ROLE = UUID.fromString("10000000-0000-0000-0000-000000000001");

    private final JdbcClient jdbc;
    private final AuditService audit;

    public AccessService(JdbcClient jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** Organization-wide grants are inherited by projects. Project grants never flow upward or sideways. */
    public Set<String> permissions(UUID user, UUID org, UUID project) {
        return new HashSet<>(jdbc.sql("""
                        select distinct rp.permission_code from role_assignments a
                        join role_permissions rp on rp.role_id = a.role_id
                        where a.user_id = :user and a.organization_id = :org
                          and (a.project_id is null or a.project_id = cast(:project as uuid))""")
                .param("user", user).param("org", org).param("project", project)
                .query(String.class).list());
    }

    public void require(UUID user, UUID org, UUID project, String permission) {
        switch (AccessPolicy.decide(permissions(user, org, project), permission)) {
            case ALLOW -> { }
            case HIDE -> {
                audit.failure(user, org, project, permission, "DENIED");
                throw ApiException.notFound();
            }
            case DENY -> {
                audit.failure(user, org, project, permission, "DENIED");
                throw ApiException.forbidden();
            }
        }
    }

    public boolean isMember(UUID user, UUID org) {
        return jdbc.sql("select count(*) from organization_members where user_id = ? and organization_id = ?")
                .params(user, org).query(Long.class).single() > 0;
    }

    public void requireMember(UUID user, UUID org) {
        if (!isMember(user, org)) throw ApiException.notFound();
    }

    /** The role must be built-in or belong to this organization. */
    public Set<String> rolePermissions(UUID role, UUID org) {
        long visible = jdbc.sql("select count(*) from roles where id = ? and (organization_id is null or organization_id = ?)")
                .params(role, org).query(Long.class).single();
        if (visible == 0) throw ApiException.badRequest("Unknown role");
        return new HashSet<>(jdbc.sql("select permission_code from role_permissions where role_id = ?")
                .param(role).query(String.class).list());
    }

    public void requireCanGrant(UUID user, UUID org, UUID project, UUID role) {
        if (!AccessPolicy.canGrant(permissions(user, org, project), rolePermissions(role, org))) {
            audit.failure(user, org, project, "iam.role.assign", "DENIED");
            throw ApiException.forbidden();
        }
    }
}
