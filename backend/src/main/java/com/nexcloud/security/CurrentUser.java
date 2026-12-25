package com.nexcloud.security;

import java.util.UUID;

/** The authenticated principal, injected with @AuthenticationPrincipal. */
public record CurrentUser(UUID id, UUID sessionId) {
}
