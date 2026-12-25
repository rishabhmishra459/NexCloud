package com.nexcloud.project;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.iam.AccessService;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ProjectService {
    private final ProjectRepository projects;
    private final AccessService access;
    private final AuditService audit;
    private final JdbcClient jdbc;

    public ProjectService(ProjectRepository projects, AccessService access, AuditService audit, JdbcClient jdbc) {
        this.projects = projects;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** The single way to load a project for a caller: the organization comes from the row, never the request. */
    public Project authorize(UUID user, UUID projectId, String permission) {
        Project p = projects.findById(projectId)
                .filter(x -> x.getStatus() != Project.Status.DELETED)
                .orElseThrow(ApiException::notFound);
        access.require(user, p.getOrganizationId(), p.getId(), permission);
        return p;
    }

    public Project create(UUID user, UUID org, String name, String description) {
        access.require(user, org, null, "project.create");
        Project p = new Project();
        p.setOrganizationId(org);
        p.setName(name.trim());
        p.setDescription(description);
        p.setSlug(Slugs.of(name, p.getId().toString().substring(0, 8)));
        p = projects.saveAndFlush(p);
        audit.success(user, org, p.getId(), "project.create", "project", p.getId());
        return p;
    }

    public List<Project> list(UUID user, UUID org) {
        access.requireMember(user, org);
        return projects.visibleTo(user, org);
    }

    public Project update(UUID user, UUID id, String name, String description, Boolean archived) {
        Project p = authorize(user, id, "project.update");
        if (name != null) {
            if (name.isBlank()) throw ApiException.badRequest("Name cannot be blank");
            p.setName(name.trim());
        }
        if (description != null) p.setDescription(description);
        if (archived != null) p.setStatus(archived ? Project.Status.ARCHIVED : Project.Status.ACTIVE);
        audit.success(user, p.getOrganizationId(), id, "project.update", "project", id);
        return p;
    }

    public void delete(UUID user, UUID id) {
        Project p = authorize(user, id, "project.delete");
        long live = jdbc.sql("select count(*) from compute_instances where project_id = ? and status <> 'DELETED'")
                .param(id).query(Long.class).single();
        if (live > 0) throw ApiException.conflict("Delete the project's virtual machines first");
        p.setStatus(Project.Status.DELETED);
        audit.success(user, p.getOrganizationId(), id, "project.delete", "project", id);
    }
}
