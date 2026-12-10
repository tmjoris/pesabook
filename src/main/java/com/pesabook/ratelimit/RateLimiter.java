package com.pesabook.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * A fixed window counter per caller, kept in Redis so every instance shares it.
 *
 * The count and its expiry are set in one Lua script. Doing INCR and then
 * EXPIRE as two calls leaves a gap where a crash keeps a key forever, and that
 * caller is then limited forever.
 *
 * Like the idempotency gate, this fails open: if Redis is down every request is
 * let through. A limiter is protection against a noisy client, and losing it
 * for a while is better than turning a cache outage into a payments outage.
 */
@Component
public class RateLimiter {

    public record Decision(boolean allowed, long limit, long remaining, long retryAfterSeconds) {
    }

    private static final String PREFIX = "pesabook:rate:";
    private static final long WINDOW_SECONDS = 60;

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> COUNT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return {count, redis.call('TTL', KEYS[1])}
            """, List.class);

    private final StringRedisTemplate redis;
    private final long perMinute;

    public RateLimiter(StringRedisTemplate redis,
                       @Value("${pesabook.rate-limit.per-minute:120}") long perMinute) {
        this.redis = redis;
        this.perMinute = perMinute;
    }

    public Decision check(String caller) {
        try {
            List<?> result = redis.execute(COUNT, List.of(PREFIX + caller), Long.toString(WINDOW_SECONDS));
            long count = ((Number) result.get(0)).longValue();
            long ttl = Math.max(1, ((Number) result.get(1)).longValue());
            return new Decision(count <= perMinute, perMinute, Math.max(0, perMinute - count), ttl);
        } catch (RuntimeException e) {
            return new Decision(true, perMinute, perMinute, 0);
        }
    }
}
