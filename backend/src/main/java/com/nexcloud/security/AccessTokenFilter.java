package com.nexcloud.security;

import com.nexcloud.auth.UserSessionRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reads the access JWT from its HttpOnly cookie. We deliberately do not use the OAuth2
 * resource-server DSL: it exempts token-bearing requests from CSRF checks, which is
 * wrong when the token travels in a cookie.
 */
@Component
public class AccessTokenFilter extends OncePerRequestFilter {
    public static final String COOKIE = "nc_access";

    private final JwtDecoder decoder;
    private final UserSessionRepository sessions;

    public AccessTokenFilter(JwtDecoder decoder, UserSessionRepository sessions) {
        this.decoder = decoder;
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String token = read(req, COOKIE);
        if (token != null) {
            try {
                Jwt jwt = decoder.decode(token);
                UUID sessionId = UUID.fromString(jwt.getClaimAsString("sid"));
                // Checked on every request so that logout and revocation take effect at once.
                if (sessions.isActive(sessionId, Instant.now())) {
                    var principal = new CurrentUser(UUID.fromString(jwt.getSubject()), sessionId);
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(principal, null, List.of()));
                }
            } catch (JwtException | IllegalArgumentException ignored) {
                // Invalid token: the request continues unauthenticated and is rejected with 401.
            }
        }
        chain.doFilter(req, res);
    }

    public static String read(HttpServletRequest req, String name) {
        if (req.getCookies() == null) return null;
        for (Cookie c : req.getCookies()) {
            if (c.getName().equals(name)) return c.getValue();
        }
        return null;
    }
}
