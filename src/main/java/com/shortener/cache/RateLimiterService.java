package com.shortener.cache;

import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Distributed token-bucket rate limiter backed by Redis.
 *
 * Why Redis and not an in-memory counter: with N stateless API instances
 * behind a load balancer, a per-instance in-memory limiter only limits
 * traffic to *that* instance, letting a client bypass the limit by simply
 * spreading requests across nodes. Redis gives one shared, atomic counter
 * every node consults, so the limit is enforced cluster-wide.
 *
 * The check-and-decrement is done in a single Lua script so the read
 * (current token count) and write (decrement) are atomic - without this,
 * two concurrent requests could both read "1 token left" and both proceed,
 * a classic race condition in naive rate limiter implementations.
 */
@Service
public class RateLimiterService {

    private static final String LUA_SCRIPT = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refill_tokens = tonumber(ARGV[2])
            local refill_period = tonumber(ARGV[3])

            local bucket = redis.call('HMGET', key, 'tokens', 'timestamp')
            local tokens = tonumber(bucket[1])
            local timestamp = tonumber(bucket[2])
            local now = tonumber(ARGV[4])

            if tokens == nil then
                tokens = capacity
                timestamp = now
            end

            local elapsed = math.max(0, now - timestamp)
            local refill = math.floor(elapsed / refill_period) * refill_tokens
            tokens = math.min(capacity, tokens + refill)

            if refill > 0 then
                timestamp = now
            end

            local allowed = 0
            if tokens > 0 then
                tokens = tokens - 1
                allowed = 1
            end

            redis.call('HMSET', key, 'tokens', tokens, 'timestamp', timestamp)
            redis.call('EXPIRE', key, refill_period * 2)

            return allowed
            """;

    private final RedisTemplate<String, Object> redisTemplate;
    private final DefaultRedisScript<Long> script;

    public RateLimiterService(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script = new DefaultRedisScript<>(LUA_SCRIPT, Long.class);
    }

    /**
     * @param bucketKey     unique key per (user/IP, endpoint), e.g. "ratelimit:create:user:42"
     * @param capacity      max tokens (burst size)
     * @param refillTokens  tokens added per refill period
     * @param refillPeriodSeconds refill cadence in seconds
     * @return true if the request is allowed, false if the caller should be throttled
     */
    public boolean tryConsume(String bucketKey, int capacity, int refillTokens, int refillPeriodSeconds) {
        try {
            Long result = redisTemplate.execute(
                    script,
                    List.of(bucketKey),
                    capacity, refillTokens, refillPeriodSeconds, System.currentTimeMillis() / 1000
            );
            return result != null && result == 1L;
        } catch (Exception e) {
            // Fail-open: if Redis is unavailable, don't take down URL creation/
            // redirects over a rate limiter outage. This is a deliberate
            // availability-over-strictness tradeoff for this component.
            return true;
        }
    }
}
