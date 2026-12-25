package com.nexcloud.common;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nexcloud")
public record AppProperties(String jwtSecret, String publicUrl, String mailFrom, String resendApiKey,
                            boolean cookieSecure, List<String> allowedOrigins, Duration accessTtl,
                            Duration refreshTtl, int loginMaxAttempts, Duration loginWindow) {
}
