package com.nexcloud.project;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProjectRepository extends JpaRepository<Project, UUID> {

    /** Only projects the user holds project.read on, directly or through the organization. */
    @Query(value = """
            select p.* from projects p where p.organization_id = :org and p.status <> 'DELETED'
            and exists (select 1 from role_assignments a join role_permissions rp on rp.role_id = a.role_id
                        where a.user_id = :user and a.organization_id = p.organization_id
                          and (a.project_id is null or a.project_id = p.id)
                          and rp.permission_code = 'project.read')
            order by p.name""", nativeQuery = true)
    List<Project> visibleTo(UUID user, UUID org);
}
