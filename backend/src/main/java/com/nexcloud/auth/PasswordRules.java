package com.nexcloud.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** Length over composition rules (NIST SP 800-63B). No framework dependencies. */
public final class PasswordRules {
    private static final Set<String> COMMON = Set.of(
            "password1234", "123456789012", "qwertyuiopas", "passwordpassword", "letmeinletmein");

    private PasswordRules() { }

    /** Returns null when acceptable, otherwise the reason. */
    public static String problem(String password, String email) {
        if (password == null || password.length() < 12) return "Password must be at least 12 characters";
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) return "Password is too long (72 bytes maximum)";
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower) || lower.chars().distinct().count() < 5) return "Password is too easy to guess";
        String local = email.toLowerCase(Locale.ROOT).split("@")[0];
        if (local.length() >= 4 && lower.contains(local)) return "Password must not contain your email name";
        return null;
    }
}
