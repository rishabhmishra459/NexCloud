package com.nexcloud.auth;

import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.common.AppProperties;
import com.nexcloud.common.RequestContext;
import com.nexcloud.common.Tokens;
import com.nexcloud.notification.Mailer.Mail;
import com.nexcloud.security.SecurityConfig;
import com.nexcloud.user.User;
import com.nexcloud.user.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    public record TokenPair(String access, String refresh) { }

    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final JwtEncoder jwt;
    private final Throttle throttle;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final AppProperties props;
    private final String dummyHash;

    public AuthService(UserRepository users, UserSessionRepository sessions, JdbcClient jdbc, PasswordEncoder encoder,
                       JwtEncoder jwt, Throttle throttle, AuditService audit, ApplicationEventPublisher events,
                       AppProperties props) {
        this.users = users;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.jwt = jwt;
        this.throttle = throttle;
        this.audit = audit;
        this.events = events;
        this.props = props;
        this.dummyHash = encoder.encode(Tokens.random());
    }

    @Transactional
    public void register(String email, String displayName, String password) {
        throttle.hit("register:" + RequestContext.clientIp(), 10, props.loginWindow());
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        requireStrong(password, normalized);
        String hash = encoder.encode(password); // always hashed, to keep timing uniform
        if (users.findByEmailIgnoreCase(normalized).isPresent()) {
            events.publishEvent(new Mail(normalized, "NexCloud sign-up attempt",
                    "Someone tried to register with your email. You already have an account; "
                            + "use 'Forgot password' if needed."));
            return;
        }
        User user = new User();
        user.setEmail(normalized);
        user.setDisplayName(displayName.trim());
        user.setPasswordHash(hash);
        users.saveAndFlush(user);
        String token = Tokens.random();
        jdbc.sql("insert into email_verification_tokens (id, user_id, token_hash, expires_at) "
                        + "values (?,?,?, now() + interval '24 hours')")
                .params(UUID.randomUUID(), user.getId(), Tokens.sha256(token)).update();
        // The token sits in the URL fragment, which browsers do not send to servers or proxies.
        events.publishEvent(new Mail(normalized, "Verify your NexCloud email",
                "Verify your account: " + props.publicUrl() + "/verify-email#token=" + token
                        + "\n\nIf you did not sign up, ignore this message."));
    }

    @Transactional
    public void verifyEmail(String token) {
        UUID userId = consume("email_verification_tokens", token);
        users.findById(userId).orElseThrow().setEmailVerified(true);
    }

    @Transactional
    public TokenPair login(String email, String password, String userAgent) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        String ip = RequestContext.clientIp();
        String key = "login:" + Tokens.sha256(normalized) + ":" + ip;
        throttle.hit("login-ip:" + ip, 50, props.loginWindow());
        throttle.hit(key, props.loginMaxAttempts(), props.loginWindow());

        User user = users.findByEmailIgnoreCase(normalized).orElse(null);
        boolean matches = encoder.matches(password, user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !matches || !user.isEmailVerified()) {
            audit.failure(user == null ? null : user.getId(), null, null, "auth.login", "FAILURE");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password, or email not yet verified");
        }
        throttle.clear(key);

        UserSession session = new UserSession();
        session.setUserId(user.getId());
        session.setIpAddress(ip);
        session.setUserAgent(userAgent == null ? null : userAgent.substring(0, Math.min(userAgent.length(), 300)));
        session.setExpiresAt(Instant.now().plus(props.refreshTtl()));
        sessions.saveAndFlush(session);
        audit.success(user.getId(), null, null, "auth.login", "session", session.getId());
        return issue(session);
    }

    /** Rotates the refresh token. Presenting a used token revokes the whole session. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair refresh(String raw) {
        if (raw == null) throw expired();
        String hash = Tokens.sha256(raw);
        UUID sessionId = jdbc.sql("select session_id from refresh_tokens where token_hash = ?")
                .param(hash).query(UUID.class).optional().orElseThrow(AuthService::expired);
        UserSession session = sessions.findById(sessionId).orElseThrow(AuthService::expired);
        if (session.getRevokedAt() != null || session.getExpiresAt().isBefore(Instant.now())) throw expired();

        int claimed = jdbc.sql("update refresh_tokens set used_at = now() "
                        + "where token_hash = ? and used_at is null and expires_at > now()")
                .param(hash).update();
        if (claimed == 0) {
            session.setRevokedAt(Instant.now());
            audit.success(session.getUserId(), null, null, "auth.refresh_reuse_detected", "session", sessionId);
            throw expired();
        }
        session.setLastSeenAt(Instant.now());
        return issue(session);
    }

    @Transactional
    public void logout(String rawRefresh) {
        if (rawRefresh == null) return;
        jdbc.sql("select session_id from refresh_tokens where token_hash = ?")
                .param(Tokens.sha256(rawRefresh)).query(UUID.class).optional()
                .flatMap(sessions::findById)
                .ifPresent(s -> {
                    s.setRevokedAt(Instant.now());
                    audit.success(s.getUserId(), null, null, "auth.logout", "session", s.getId());
                });
    }

    @Transactional
    public void forgotPassword(String email) {
        throttle.hit("forgot:" + RequestContext.clientIp(), 5, props.loginWindow());
        users.findByEmailIgnoreCase(email.trim()).ifPresent(user -> {
            String token = Tokens.random();
            jdbc.sql("insert into password_reset_tokens (id, user_id, token_hash, expires_at) "
                            + "values (?,?,?, now() + interval '30 minutes')")
                    .params(UUID.randomUUID(), user.getId(), Tokens.sha256(token)).update();
            events.publishEvent(new Mail(user.getEmail(), "Reset your NexCloud password",
                    "Reset your password (valid 30 minutes): " + props.publicUrl() + "/reset-password#token=" + token));
        });
    }

    @Transactional
    public void resetPassword(String token, String password) {
        UUID userId = consume("password_reset_tokens", token);
        User user = users.findById(userId).orElseThrow();
        requireStrong(password, user.getEmail()); // throwing rolls back, so the link stays usable
        user.setPasswordHash(encoder.encode(password));
        user.setEmailVerified(true); // the reset link proves control of the mailbox
        users.saveAndFlush(user);
        jdbc.sql("update password_reset_tokens set used_at = now() where user_id = ? and used_at is null")
                .param(userId).update();
        sessions.revokeAll(userId, Instant.now());
        audit.success(userId, null, null, "auth.password_reset", "user", userId);
    }

    @Transactional
    public void changePassword(UUID userId, UUID currentSession, String current, String next) {
        throttle.hit("change-password:" + userId, props.loginMaxAttempts(), props.loginWindow());
        User user = users.findById(userId).orElseThrow();
        if (!encoder.matches(current, user.getPasswordHash())) throw ApiException.badRequest("Current password is wrong");
        requireStrong(next, user.getEmail());
        user.setPasswordHash(encoder.encode(next));
        users.saveAndFlush(user);
        sessions.revokeOthers(userId, currentSession, Instant.now());
        audit.success(userId, null, null, "auth.password_change", "user", userId);
    }

    /** Single use: the conditional update lets only one caller win. */
    private UUID consume(String table, String token) {
        // table is always one of two constants in this class, never user input
        return jdbc.sql("update " + table + " set used_at = now() "
                        + "where token_hash = ? and used_at is null and expires_at > now() returning user_id")
                .param(Tokens.sha256(token)).query(UUID.class).optional()
                .orElseThrow(() -> ApiException.badRequest("This link is invalid or has expired"));
    }

    private TokenPair issue(UserSession session) {
        String refresh = Tokens.random();
        jdbc.sql("insert into refresh_tokens (id, session_id, token_hash, expires_at) "
                        + "select ?, id, ?, expires_at from user_sessions where id = ?")
                .params(UUID.randomUUID(), Tokens.sha256(refresh), session.getId()).update();
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(SecurityConfig.ISSUER)
                .audience(List.of(SecurityConfig.AUDIENCE))
                .subject(session.getUserId().toString())
                .claim("sid", session.getId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(props.accessTtl()))
                .build();
        String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new TokenPair(access, refresh);
    }

    private void requireStrong(String password, String email) {
        String problem = PasswordRules.problem(password, email);
        if (problem != null) throw ApiException.badRequest(problem);
    }

    private static ApiException expired() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Session expired. Sign in again.");
    }
}
