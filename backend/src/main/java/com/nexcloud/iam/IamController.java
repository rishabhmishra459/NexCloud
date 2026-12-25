package com.nexcloud.iam;

import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/iam")
public class IamController {
    record NewRole(@NotNull UUID organizationId, @NotBlank @Size(max = 80) String name,
                   @NotEmpty Set<String> permissions) { }
    record Assignment(@NotNull UUID organizationId, UUID projectId, @NotNull UUID userId, @NotNull UUID roleId) { }
    record Invite(@NotNull UUID organizationId, UUID projectId, @NotBlank @Email @Size(max = 254) String email,
                  @NotNull UUID roleId) { }
    record Accept(@NotBlank @Size(max = 100) String token) { }

    private final IamService iam;

    public IamController(IamService iam) { this.iam = iam; }

    @GetMapping("/roles")
    List<Map<String, Object>> roles(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        return iam.roles(me.id(), organizationId);
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> createRole(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewRole r) {
        return Map.of("id", iam.createRole(me.id(), r.organizationId(), r.name(), r.permissions()));
    }

    @GetMapping("/members")
    List<Map<String, Object>> members(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        return iam.members(me.id(), organizationId);
    }

    @PostMapping("/role-assignments")
    @ResponseStatus(HttpStatus.CREATED)
    void assign(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody Assignment a) {
        iam.assign(me.id(), a.organizationId(), a.projectId(), a.userId(), a.roleId());
    }

    @DeleteMapping("/role-assignments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unassign(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id, @RequestParam UUID organizationId) {
        iam.unassign(me.id(), organizationId, id);
    }

    @DeleteMapping("/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID userId,
                @RequestParam UUID organizationId) {
        iam.removeMember(me.id(), organizationId, userId);
    }

    @PostMapping("/invitations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void invite(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody Invite i) {
        iam.invite(me.id(), i.organizationId(), i.projectId(), i.email(), i.roleId());
    }

    @PostMapping("/invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody Accept a) {
        iam.accept(me.id(), a.token());
    }
}
