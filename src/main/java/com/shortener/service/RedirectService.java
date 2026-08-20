package com.shortener.service;

import com.shortener.cache.UrlCacheService;
import com.shortener.entity.ShortUrl;
import com.shortener.exception.ResourceNotFoundException;
import com.shortener.repository.ShortUrlRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * The hottest path in the system: GET /{shortCode}.
 *
 * Lookup order:
 *   1. Redis positive cache (fast path - this should serve the vast
 *      majority of production traffic for any URL that isn't brand new).
 *   2. Redis negative cache (fast-reject codes recently confirmed missing).
 *   3. PostgreSQL (source of truth), with the result written back into
 *      Redis afterwards so subsequent requests hit the fast path.
 *
 * Click tracking is deliberately NOT on this thread's critical path - see
 * AnalyticsService, which is invoked async so a slow analytics write (or a
 * DB hiccup) can never add latency to a redirect.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RedirectService {

    private final ShortUrlRepository shortUrlRepository;
    private final UrlCacheService urlCacheService;
    private final AnalyticsService analyticsService;

    @Transactional(readOnly = true)
    public String resolve(String shortCode, HttpServletRequest request) {

        String longUrl = urlCacheService.getLongUrl(shortCode);

        if (longUrl != null) {
            recordClickAsync(shortCode, request);
            return longUrl;
        }

        if (urlCacheService.isKnownMissing(shortCode)) {
            throw new ResourceNotFoundException("Short URL not found: " + shortCode);
        }

        // Cache miss - fall back to the database.
        Optional<ShortUrl> found = shortUrlRepository.findByShortCode(shortCode);

        if (found.isEmpty() || !found.get().isResolvable()) {
            urlCacheService.cacheMissing(shortCode);
            throw new ResourceNotFoundException("Short URL not found or expired: " + shortCode);
        }

        ShortUrl entity = found.get();
        urlCacheService.cacheUrl(shortCode, entity.getLongUrl());
        recordClickAsync(shortCode, request);

        return entity.getLongUrl();
    }

    private void recordClickAsync(String shortCode, HttpServletRequest request) {
        String ip = extractClientIp(request);
        String userAgent = request.getHeader("User-Agent");
        String referrer = request.getHeader("Referer");
        analyticsService.recordClick(shortCode, ip, userAgent, referrer);
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // Behind a load balancer/proxy, the real client is the first entry.
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
