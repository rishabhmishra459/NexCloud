package com.nexcloud.project;

import com.nexcloud.audit.AuditService;
import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {
    record NewProject(@NotNull UUID organizationId, @NotBlank @Size(max = 100) String name,
                      @Size(max = 500) String description) { }
    record Patch(@Size(max = 100) String name, @Size(max = 500) String description, Boolean archived) { }
    record View(UUID id, UUID organizationId, String slug, String name, String description, String status) {
        static View of(Project p) {
            return new View(p.getId(), p.getOrganizationId(), p.getSlug(), p.getName(), p.getDescription(),
                    p.getStatus().name());
        }
    }

    private final ProjectService service;
    private final AuditService audit;

    public ProjectController(ProjectService service, AuditService audit) {
        this.service = service;
        this.audit = audit;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    View create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewProject b) {
        return View.of(service.create(me.id(), b.organizationId(), b.name(), b.description()));
    }

    @GetMapping
    List<View> list(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        return service.list(me.id(), organizationId).stream().map(View::of).toList();
    }

    @GetMapping("/{id}")
    View get(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        return View.of(service.authorize(me.id(), id, "project.read"));
    }

    @PatchMapping("/{id}")
    View update(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id, @Valid @RequestBody Patch b) {
        return View.of(service.update(me.id(), id, b.name(), b.description(), b.archived()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) { service.delete(me.id(), id); }

    @GetMapping("/{id}/audit-logs")
    List<Map<String, Object>> logs(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size) {
        service.authorize(me.id(), id, "audit.read");
        return audit.forProject(id, page, size);
    }
}
