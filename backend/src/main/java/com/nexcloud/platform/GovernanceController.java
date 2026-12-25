package com.nexcloud.platform;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.common.Tokens;
import com.nexcloud.iam.AccessService;
import com.nexcloud.security.CurrentUser;
import com.nexcloud.user.User;
import com.nexcloud.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** IAM permissions matrix, service accounts, Security overview, TOTP MFA, API keys, and org security policies. */
@RestController
@RequestMapping("/api/v1")
public class GovernanceController {
    private final JdbcClient jdbc;
    private final AccessService access;
    private final AuditService audit;
    private final UserRepository users;
    private final PasswordEncoder encoder;

    public GovernanceController(JdbcClient jdbc, AccessService access, AuditService audit,
                                UserRepository users, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.users = users;
        this.encoder = encoder;
    }

    // ---- IAM: Permissions matrix ----

    @GetMapping("/iam/permissions")
    List<Map<String, Object>> permissions(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "iam.role.read");
        return jdbc.sql("""
                        select p.code,
                               split_part(p.code, '.', 1) as category,
                               coalesce(string_agg(r.name, ', ' order by r.name)
                                   filter (where r.organization_id is null or r.organization_id = ?), '') as roles
                        from permissions p
                        left join role_permissions rp on rp.permission_code = p.code
                        left join roles r on r.id = rp.role_id
                        group by p.code
                        order by p.code""")
                .param(organizationId).query().listOfRows();
    }

    // ---- IAM: Service Accounts ----

    record NewServiceAccount(@NotNull UUID organizationId, UUID projectId,
                             @NotBlank @Pattern(regexp = "[a-z]([a-z0-9-]{0,61}[a-z0-9])?") String name,
                             @Size(max = 300) String description, UUID roleId) { }
    record PatchServiceAccount(Boolean disabled) { }

    @GetMapping("/iam/service-accounts")
    List<Map<String, Object>> serviceAccounts(@AuthenticationPrincipal CurrentUser me,
                                              @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "iam.user.read");
        return jdbc.sql("""
                        select sa.id, sa.organization_id as "organizationId", sa.project_id as "projectId",
                               p.name as "projectName", sa.name, sa.email, sa.description,
                               sa.role_id as "roleId", r.name as "roleName", sa.disabled,
                               sa.created_at as "createdAt"
                        from service_accounts sa
                        left join projects p on p.id = sa.project_id
                        left join roles r on r.id = sa.role_id
                        where sa.organization_id = ?
                        order by sa.created_at desc""")
                .param(organizationId).query().listOfRows();
    }

    @PostMapping("/iam/service-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createServiceAccount(@AuthenticationPrincipal CurrentUser me,
                                             @Valid @RequestBody NewServiceAccount b) {
        access.require(me.id(), b.organizationId(), b.projectId(), "iam.role.assign");
        if (b.roleId() != null) access.requireCanGrant(me.id(), b.organizationId(), b.projectId(), b.roleId());
        UUID id = UUID.randomUUID();
        String shortOrg = b.organizationId().toString().substring(0, 8);
        String email = b.name() + "@" + shortOrg + ".iam.nexcloud.local";
        jdbc.sql("""
                        insert into service_accounts (id, organization_id, project_id, name, email, description, role_id)
                        values (?,?,?,?,?,?,?)""")
                .params(id, b.organizationId(), b.projectId(), b.name(), email, b.description(), b.roleId()).update();
        audit.success(me.id(), b.organizationId(), b.projectId(), "iam.service_account.create", "service_account", id);
        return Map.of("id", id, "email", email);
    }

    @PatchMapping("/iam/service-accounts/{id}")
    @Transactional
    void patchServiceAccount(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                             @RequestParam UUID organizationId, @Valid @RequestBody PatchServiceAccount b) {
        access.require(me.id(), organizationId, null, "iam.role.assign");
        if (b.disabled() != null) {
            if (jdbc.sql("update service_accounts set disabled = ? where id = ? and organization_id = ?")
                    .params(b.disabled(), id, organizationId).update() == 0) throw ApiException.notFound();
        }
        audit.success(me.id(), organizationId, null, "iam.service_account.update", "service_account", id);
    }

    @DeleteMapping("/iam/service-accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteServiceAccount(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                              @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "iam.role.assign");
        if (jdbc.sql("delete from service_accounts where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "iam.service_account.delete", "service_account", id);
    }

    // ---- Security: Overview ----

    @GetMapping("/security/overview")
    Map<String, Object> securityOverview(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.requireMember(me.id(), organizationId);
        boolean mfaEnabled = Boolean.TRUE.equals(jdbc.sql("select enabled from user_mfa where user_id = ?")
                .param(me.id()).query(Boolean.class).optional().orElse(false));
        boolean emailVerified = Boolean.TRUE.equals(jdbc.sql("select email_verified from users where id = ?")
                .param(me.id()).query(Boolean.class).optional().orElse(false));
        long activeSessions = jdbc.sql("""
                        select count(*) from user_sessions
                        where user_id = ? and revoked_at is null and expires_at > now()""")
                .param(me.id()).query(Long.class).single();
        long activeApiKeys = jdbc.sql("""
                        select count(*) from api_keys
                        where organization_id = ? and revoked_at is null""")
                .param(organizationId).query(Long.class).single();
        long serviceAccounts = jdbc.sql("select count(*) from service_accounts where organization_id = ? and not disabled")
                .param(organizationId).query(Long.class).single();
        long deniedEvents = jdbc.sql("""
                        select count(*) from audit_logs
                        where organization_id = ? and result = 'DENIED' and created_at > now() - interval '7 days'""")
                .param(organizationId).query(Long.class).single();
        long publicBuckets = jdbc.sql("""
                        select count(*) from storage_buckets b join projects p on p.id = b.project_id
                        where p.organization_id = ? and b.public_access = true""")
                .param(organizationId).query(Long.class).single();
        Map<String, Object> policy = loadPolicy(organizationId);

        int score = 40;
        if (emailVerified) score += 15;
        if (mfaEnabled) score += 25;
        if (Boolean.TRUE.equals(policy.get("enforceMfa"))) score += 10;
        if (publicBuckets == 0) score += 10;

        var checks = List.of(
                Map.of("title", "Email address verified", "status", emailVerified ? "PASS" : "WARN",
                        "detail", emailVerified ? "Account email is verified." : "Verify your email from the link in Mailpit."),
                Map.of("title", "Two-factor authentication (TOTP)", "status", mfaEnabled ? "PASS" : "WARN",
                        "detail", mfaEnabled ? "TOTP authenticator is enrolled." : "Enable MFA in Security → MFA."),
                Map.of("title", "No public storage buckets", "status", publicBuckets == 0 ? "PASS" : "WARN",
                        "detail", publicBuckets == 0 ? "All buckets are private." : publicBuckets + " bucket(s) allow public access."),
                Map.of("title", "Organization MFA policy", "status", Boolean.TRUE.equals(policy.get("enforceMfa")) ? "PASS" : "INFO",
                        "detail", Boolean.TRUE.equals(policy.get("enforceMfa")) ? "MFA policy is enforced." : "Optional — configure in Security Policies."));

        var recentDenied = jdbc.sql("""
                        select a.id, a.action, a.result, a.ip_address as "ipAddress", a.created_at as "createdAt",
                               u.email as "actorEmail"
                        from audit_logs a left join users u on u.id = a.actor_id
                        where a.organization_id = ? and a.result = 'DENIED'
                        order by a.created_at desc limit 10""")
                .param(organizationId).query().listOfRows();

        return Map.of(
                "score", score,
                "mfaEnabled", mfaEnabled,
                "emailVerified", emailVerified,
                "activeSessions", activeSessions,
                "activeApiKeys", activeApiKeys,
                "serviceAccounts", serviceAccounts,
                "deniedEvents7d", deniedEvents,
                "publicBuckets", publicBuckets,
                "checks", checks,
                "recentDenied", recentDenied);
    }

    // ---- Security: MFA (RFC 6238 TOTP + hashed backup codes) ----

    record MfaCode(@NotBlank @Pattern(regexp = "\\d{6}", message = "enter a 6-digit code") String code) { }
    record PasswordCheck(@NotBlank String currentPassword) { }

    @GetMapping("/security/mfa")
    Map<String, Object> mfaStatus(@AuthenticationPrincipal CurrentUser me) {
        var row = jdbc.sql("select enabled, enabled_at as \"enabledAt\", secret_base32 from user_mfa where user_id = ?")
                .param(me.id()).query().listOfRows().stream().findFirst();
        boolean enabled = row.map(r -> Boolean.TRUE.equals(r.get("enabled"))).orElse(false);
        long remainingBackupCodes = jdbc.sql("select count(*) from mfa_backup_codes where user_id = ? and used_at is null")
                .param(me.id()).query(Long.class).single();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        out.put("enabledAt", row.map(r -> r.get("enabledAt")).orElse(null));
        out.put("pendingSetup", row.isPresent() && !enabled);
        out.put("remainingBackupCodes", remainingBackupCodes);
        return out;
    }

    @PostMapping("/security/mfa/setup")
    @Transactional
    Map<String, Object> mfaSetup(@AuthenticationPrincipal CurrentUser me) {
        User u = users.findById(me.id()).orElseThrow(ApiException::notFound);
        String secret = Totp.generateSecret();
        jdbc.sql("""
                        insert into user_mfa (user_id, secret_base32, enabled, enabled_at, updated_at)
                        values (?, ?, false, null, now())
                        on conflict (user_id) do update
                        set secret_base32 = excluded.secret_base32, enabled = false, enabled_at = null, updated_at = now()""")
                .params(me.id(), secret).update();
        String uri = "otpauth://totp/NexCloud:" + u.getEmail() + "?secret=" + secret + "&issuer=NexCloud";
        return Map.of("secret", secret, "otpauthUri", uri);
    }

    @PostMapping("/security/mfa/enable")
    @Transactional
    Map<String, Object> mfaEnable(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody MfaCode b) {
        String secret = jdbc.sql("select secret_base32 from user_mfa where user_id = ?")
                .param(me.id()).query(String.class).optional()
                .orElseThrow(() -> ApiException.badRequest("Start MFA setup first"));
        if (!Totp.verify(secret, b.code())) {
            throw ApiException.badRequest("Invalid 6-digit authenticator code");
        }
        jdbc.sql("update user_mfa set enabled = true, enabled_at = now(), updated_at = now() where user_id = ?")
                .param(me.id()).update();
        List<String> backupCodes = regenerateBackupCodes(me.id());
        audit.success(me.id(), null, null, "security.mfa.enable", "user", me.id());
        return Map.of("enabled", true, "backupCodes", backupCodes);
    }

    @PostMapping("/security/mfa/backup-codes")
    @Transactional
    Map<String, Object> newBackupCodes(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody PasswordCheck b) {
        verifyPassword(me.id(), b.currentPassword());
        boolean enabled = Boolean.TRUE.equals(jdbc.sql("select enabled from user_mfa where user_id = ?")
                .param(me.id()).query(Boolean.class).optional().orElse(false));
        if (!enabled) throw ApiException.badRequest("Enable MFA first");
        return Map.of("backupCodes", regenerateBackupCodes(me.id()));
    }

    @PostMapping("/security/mfa/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void mfaDisable(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody PasswordCheck b) {
        verifyPassword(me.id(), b.currentPassword());
        jdbc.sql("delete from mfa_backup_codes where user_id = ?").param(me.id()).update();
        jdbc.sql("delete from user_mfa where user_id = ?").param(me.id()).update();
        audit.success(me.id(), null, null, "security.mfa.disable", "user", me.id());
    }

    private List<String> regenerateBackupCodes(UUID userId) {
        jdbc.sql("delete from mfa_backup_codes where user_id = ?").param(userId).update();
        List<String> plain = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String raw = Tokens.random().substring(0, 10).toUpperCase(Locale.ROOT);
            String formatted = raw.substring(0, 5) + "-" + raw.substring(5);
            plain.add(formatted);
            jdbc.sql("insert into mfa_backup_codes (id, user_id, code_hash) values (?,?,?)")
                    .params(UUID.randomUUID(), userId, Tokens.sha256(formatted)).update();
        }
        return plain;
    }

    private void verifyPassword(UUID userId, String password) {
        User u = users.findById(userId).orElseThrow(ApiException::notFound);
        if (!encoder.matches(password, u.getPasswordHash())) {
            throw ApiException.badRequest("Current password is incorrect");
        }
    }

    // ---- Security: API Keys (SHA-256 hashed; secret returned only once) ----

    record NewApiKey(@NotNull UUID organizationId,
                     @NotBlank @Size(max = 80) String name,
                     @NotBlank String scope,
                     @Min(1) @Max(365) Integer expiresInDays) { }

    @GetMapping("/security/api-keys")
    List<Map<String, Object>> apiKeys(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "security.read");
        return jdbc.sql("""
                        select k.id, k.name, k.key_prefix as "keyPrefix", k.scope, k.expires_at as "expiresAt",
                               k.last_used_at as "lastUsedAt", k.revoked_at as "revokedAt",
                               k.created_at as "createdAt", u.email as "ownerEmail"
                        from api_keys k join users u on u.id = k.user_id
                        where k.organization_id = ? order by k.created_at desc""")
                .param(organizationId).query().listOfRows();
    }

    @PostMapping("/security/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createApiKey(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewApiKey b) {
        access.require(me.id(), b.organizationId(), null, "security.manage");
        if (!Set.of("read-only", "compute-admin", "storage-admin", "full-access").contains(b.scope())) {
            throw ApiException.badRequest("Invalid scope");
        }
        String raw = "nxc_" + Tokens.random();
        String prefix = raw.substring(0, 12);
        UUID id = UUID.randomUUID();
        int days = b.expiresInDays() == null ? 90 : b.expiresInDays();
        jdbc.sql("""
                        insert into api_keys (id, organization_id, user_id, name, key_prefix, key_hash, scope, expires_at)
                        values (?,?,?,?,?,?,?, now() + make_interval(days => ?))""")
                .params(id, b.organizationId(), me.id(), b.name().trim(), prefix, Tokens.sha256(raw), b.scope(), days)
                .update();
        audit.success(me.id(), b.organizationId(), null, "security.api_key.create", "api_key", id);
        return Map.of("id", id, "keyPrefix", prefix, "secret", raw);
    }

    @PostMapping("/security/api-keys/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void revokeApiKey(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                      @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "security.manage");
        if (jdbc.sql("update api_keys set revoked_at = now() where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "security.api_key.revoke", "api_key", id);
    }

    @DeleteMapping("/security/api-keys/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteApiKey(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                      @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "security.manage");
        if (jdbc.sql("delete from api_keys where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "security.api_key.delete", "api_key", id);
    }

    // ---- Security: Policies ----

    record PatchPolicy(@NotNull UUID organizationId,
                       boolean enforceMfa,
                       boolean requireVerifiedEmail,
                       @Min(12) @Max(64) int minPasswordLength,
                       @Min(1) @Max(720) int sessionTimeoutHours,
                       @Min(7) @Max(3650) int auditRetentionDays,
                       @NotBlank @Size(max = 500) String allowedIpCidrs) { }

    @GetMapping("/security/policies")
    Map<String, Object> policies(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "security.read");
        return loadPolicy(organizationId);
    }

    @PatchMapping("/security/policies")
    @Transactional
    Map<String, Object> savePolicy(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody PatchPolicy b) {
        access.require(me.id(), b.organizationId(), null, "security.manage");
        jdbc.sql("""
                        insert into security_policies (organization_id, enforce_mfa, require_verified_email,
                            min_password_length, session_timeout_hours, audit_retention_days, allowed_ip_cidrs, updated_at)
                        values (?,?,?,?,?,?,?, now())
                        on conflict (organization_id) do update set
                            enforce_mfa = excluded.enforce_mfa,
                            require_verified_email = excluded.require_verified_email,
                            min_password_length = excluded.min_password_length,
                            session_timeout_hours = excluded.session_timeout_hours,
                            audit_retention_days = excluded.audit_retention_days,
                            allowed_ip_cidrs = excluded.allowed_ip_cidrs,
                            updated_at = now()""")
                .params(b.organizationId(), b.enforceMfa(), b.requireVerifiedEmail(), b.minPasswordLength(),
                        b.sessionTimeoutHours(), b.auditRetentionDays(), b.allowedIpCidrs().trim()).update();
        audit.success(me.id(), b.organizationId(), null, "security.policy.update", "organization", b.organizationId());
        return loadPolicy(b.organizationId());
    }

    private Map<String, Object> loadPolicy(UUID org) {
        return jdbc.sql("""
                        select enforce_mfa as "enforceMfa", require_verified_email as "requireVerifiedEmail",
                               min_password_length as "minPasswordLength", session_timeout_hours as "sessionTimeoutHours",
                               audit_retention_days as "auditRetentionDays", allowed_ip_cidrs as "allowedIpCidrs",
                               updated_at as "updatedAt"
                        from security_policies where organization_id = ?""")
                .param(org).query().listOfRows().stream().findFirst()
                .orElse(Map.of(
                        "enforceMfa", false,
                        "requireVerifiedEmail", true,
                        "minPasswordLength", 12,
                        "sessionTimeoutHours", 168,
                        "auditRetentionDays", 90,
                        "allowedIpCidrs", "0.0.0.0/0"));
    }
}
