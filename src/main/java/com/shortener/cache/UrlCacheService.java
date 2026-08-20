package com.shortener.cache;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Caches shortCode -> longUrl so the hot redirect path avoids a DB round trip
 * on repeat hits. This is the single biggest lever for redirect latency at
 * scale: a well-cached shortener serves the overwhelming majority of
 * redirects entirely from Redis.
 *
 * Two cache layers are used:
 *  - "url:{code}"      -> the destination URL (positive cache)
 *  - "url:404:{code}"  -> a short-lived marker for codes confirmed NOT to
 *                          exist, so repeated requests for a bad/typo'd code
 *                          (or a scraper hammering random codes) don't each
 *                          fall through to Postgres.
 */
@Service
public class UrlCacheService {

    private static final String POSITIVE_PREFIX = "url:";
    private static final String NEGATIVE_PREFIX = "url:404:";
    private static final Object TOMBSTONE = "1";

    private final RedisTemplate<String, Object> redisTemplate;
    private final Duration positiveTtl;
    private final Duration negativeTtl;

    public UrlCacheService(
            RedisTemplate<String, Object> redisTemplate,
            @Value("${app.cache.url-ttl-seconds}") long positiveTtlSeconds,
            @Value("${app.cache.negative-ttl-seconds}") long negativeTtlSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.positiveTtl = Duration.ofSeconds(positiveTtlSeconds);
        this.negativeTtl = Duration.ofSeconds(negativeTtlSeconds);
    }

    public String getLongUrl(String shortCode) {
        Object value = redisTemplate.opsForValue().get(POSITIVE_PREFIX + shortCode);
        return value != null ? value.toString() : null;
    }

    public boolean isKnownMissing(String shortCode) {
        return redisTemplate.hasKey(NEGATIVE_PREFIX + shortCode);
    }

    public void cacheUrl(String shortCode, String longUrl) {
        redisTemplate.opsForValue().set(POSITIVE_PREFIX + shortCode, longUrl, positiveTtl);
    }

    public void cacheMissing(String shortCode) {
        redisTemplate.opsForValue().set(NEGATIVE_PREFIX + shortCode, TOMBSTONE, negativeTtl);
    }

    public void evict(String shortCode) {
        redisTemplate.delete(POSITIVE_PREFIX + shortCode);
        redisTemplate.delete(NEGATIVE_PREFIX + shortCode);
    }

    /** Called right after creation so the very first redirect is already a cache hit. */
    public void warmUp(String shortCode, String longUrl) {
        cacheUrl(shortCode, longUrl);
    }
}
