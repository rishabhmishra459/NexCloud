package com.nexcloud.auth;

import com.nexcloud.common.ApiException;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Fixed-window counters in Redis. If Redis is down, requests fail closed. */
@Component
public class Throttle {
    private final StringRedisTemplate redis;

    public Throttle(StringRedisTemplate redis) { this.redis = redis; }

    public void hit(String key, int max, Duration window) {
        String k = "throttle:" + key;
        redis.opsForValue().setIfAbsent(k, "0", window); // the expiry is set atomically with the key
        Long n = redis.opsForValue().increment(k);
        if (n == null || n > max) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.");
        }
    }

    public void clear(String key) { redis.delete("throttle:" + key); }
}
