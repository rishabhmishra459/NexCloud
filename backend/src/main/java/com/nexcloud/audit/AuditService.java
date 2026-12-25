package com.nexcloud.audit;

import com.nexcloud.common.RequestContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Append-only audit trail. Never pass passwords, tokens or request bodies here. */
@Service
public class AuditService {
    private final JdbcClient jdbc;

    public AuditService(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** Joins the caller's transaction, so a rolled-back change leaves no success record. */
    @Transactional
    public void success(UUID actor, UUID org, UUID project, String action, String type, UUID resource) {
        insert(actor, org, project, action, type, resource, "SUCCESS");
    }

    /** Commits on its own, so the record survives the caller's rollback. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failure(UUID actor, UUID org, UUID project, String action, String result) {
        insert(actor, org, project, action, null, null, result);
    }

    private void insert(UUID actor, UUID org, UUID project, String action, String type, UUID resource, String result) {
        jdbc.sql("""
                insert into audit_logs (id, actor_id, organization_id, project_id, action, resource_type,
                    resource_id, result, correlation_id, ip_address)
                values (?,?,?,?,?,?,?,?,?,?)""")
                .params(UUID.randomUUID(), actor, org, project, action, type, resource, result,
                        MDC.get(RequestContext.MDC_KEY), RequestContext.clientIp())
                .update();
    }

    private static final String SELECT = """
            select a.id, a.action, a.result, a.resource_type as "resourceType", a.resource_id as "resourceId",
                   a.project_id as "projectId", a.created_at as "createdAt", a.ip_address as "ipAddress",
                   a.correlation_id as "correlationId", u.email as "actorEmail"
            from audit_logs a left join users u on u.id = a.actor_id
            """;

    public List<Map<String, Object>> forOrganization(UUID org, int page, int size) {
        return page(SELECT + " where a.organization_id = ?", org, page, size);
    }

    public List<Map<String, Object>> forProject(UUID project, int page, int size) {
        return page(SELECT + " where a.project_id = ?", project, page, size);
    }

    private List<Map<String, Object>> page(String sql, UUID id, int page, int size) {
        int limit = Math.clamp(size, 1, 100);
        return jdbc.sql(sql + " order by a.created_at desc, a.id limit ? offset ?")
                .params(id, limit, (long) Math.max(page, 0) * limit)
                .query().listOfRows();
    }
}
