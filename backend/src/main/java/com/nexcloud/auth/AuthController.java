package com.nexcloud.auth;

import com.nexcloud.common.AppProperties;
import com.nexcloud.security.AccessTokenFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private static final String REFRESH = "nc_refresh";

    record Register(@NotBlank @Email @Size(max = 254) String email,
                    @NotBlank @Size(max = 100) String displayName,
                    @NotBlank @Size(max = 200) String password) { }
    record Login(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 200) String password) { }
    record TokenOnly(@NotBlank @Size(max = 100) String token) { }
    record EmailOnly(@NotBlank @Email @Size(max = 254) String email) { }
    record Reset(@NotBlank @Size(max = 100) String token, @NotBlank @Size(max = 200) String password) { }

    private final AuthService auth;
    private final AppProperties props;

    public AuthController(AuthService auth, AppProperties props) {
        this.auth = auth;
        this.props = props;
    }

    /** Lets a fresh browser obtain its XSRF-TOKEN cookie. */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void csrf() { }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> register(@Valid @RequestBody Register r) {
        auth.register(r.email(), r.displayName(), r.password());
        return Map.of("message", "Check your email to continue.");
    }

    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verify(@Valid @RequestBody TokenOnly r) { auth.verifyEmail(r.token()); }

    @PostMapping("/login")
    ResponseEntity<Void> login(@Valid @RequestBody Login r, HttpServletRequest req) {
        return cookies(auth.login(r.email(), r.password(), req.getHeader(HttpHeaders.USER_AGENT)));
    }

    @PostMapping("/refresh")
    ResponseEntity<Void> refresh(HttpServletRequest req) {
        return cookies(auth.refresh(AccessTokenFilter.read(req, REFRESH)));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(HttpServletRequest req) {
        auth.logout(AccessTokenFilter.read(req, REFRESH));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie(AccessTokenFilter.COOKIE, "", "/api", Duration.ZERO))
                .header(HttpHeaders.SET_COOKIE, cookie(REFRESH, "", "/api/v1/auth", Duration.ZERO))
                .build();
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> forgot(@Valid @RequestBody EmailOnly r) {
        auth.forgotPassword(r.email());
        return Map.of("message", "If that account exists, a reset link has been sent.");
    }

    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@Valid @RequestBody Reset r) { auth.resetPassword(r.token(), r.password()); }

    private ResponseEntity<Void> cookies(AuthService.TokenPair t) {
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie(AccessTokenFilter.COOKIE, t.access(), "/api", props.accessTtl()))
                .header(HttpHeaders.SET_COOKIE, cookie(REFRESH, t.refresh(), "/api/v1/auth", props.refreshTtl()))
                .build();
    }

    private String cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value).httpOnly(true).secure(props.cookieSecure())
                .sameSite("Strict").path(path).maxAge(maxAge).build().toString();
    }
}
