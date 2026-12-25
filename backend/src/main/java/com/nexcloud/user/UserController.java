package com.nexcloud.user;

import com.nexcloud.audit.AuditService;
import com.nexcloud.auth.AuthService;
import com.nexcloud.auth.UserSessionRepository;
import com.nexcloud.common.ApiException;
import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
public class UserController {
    record Profile(UUID id, String email, String displayName) { }
    record ProfileUpdate(@NotBlank @Size(max = 100) String displayName) { }
    record PasswordChange(@NotBlank @Size(max = 200) String currentPassword,
                          @NotBlank @Size(max = 200) String newPassword) { }
    record SessionView(UUID id, String userAgent, String ipAddress, Instant createdAt, Instant lastSeenAt,
                       boolean current) { }

    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final AuthService auth;
    private final AuditService audit;

    public UserController(UserRepository users, UserSessionRepository sessions, AuthService auth, AuditService audit) {
        this.users = users;
        this.sessions = sessions;
        this.auth = auth;
        this.audit = audit;
    }

    @GetMapping
    Profile me(@AuthenticationPrincipal CurrentUser me) {
        return view(users.findById(me.id()).orElseThrow(ApiException::notFound));
    }

    @PatchMapping
    @Transactional
    public Profile update(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody ProfileUpdate body) {
        User u = users.findById(me.id()).orElseThrow(ApiException::notFound);
        u.setDisplayName(body.displayName().trim());
        return view(u);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void password(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody PasswordChange body) {
        auth.changePassword(me.id(), me.sessionId(), body.currentPassword(), body.newPassword());
    }

    @GetMapping("/sessions")
    List<SessionView> sessions(@AuthenticationPrincipal CurrentUser me) {
        return sessions.findByUserIdAndRevokedAtIsNullAndExpiresAtAfterOrderByLastSeenAtDesc(me.id(), Instant.now())
                .stream().map(s -> new SessionView(s.getId(), s.getUserAgent(), s.getIpAddress(), s.getCreatedAt(),
                        s.getLastSeenAt(), s.getId().equals(me.sessionId())))
                .toList();
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void revoke(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id) {
        // Scoped by owner, so one user can never revoke another's session.
        if (sessions.revoke(id, me.id(), Instant.now()) == 0) throw ApiException.notFound();
        audit.success(me.id(), null, null, "session.revoke", "session", id);
    }

    @DeleteMapping("/sessions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void revokeAll(@AuthenticationPrincipal CurrentUser me) {
        sessions.revokeAll(me.id(), Instant.now());
        audit.success(me.id(), null, null, "session.revoke_all", "user", me.id());
    }

    private Profile view(User u) { return new Profile(u.getId(), u.getEmail(), u.getDisplayName()); }
}
