package com.shortener.controller;

import com.shortener.cache.RateLimiterService;
import com.shortener.exception.RateLimitExceededException;
import com.shortener.service.RedirectService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Public redirect endpoint - deliberately not under /api so short links stay
 * short (e.g. https://sho.rt/aB3xQ9z instead of https://sho.rt/api/aB3xQ9z).
 */
@RestController
@Tag(name = "Redirect", description = "The public hot-path: resolve a short code to its destination")
@RequiredArgsConstructor
public class RedirectController {

    private final RedirectService redirectService;
    private final RateLimiterService rateLimiterService;

    @Value("${app.rate-limit.redirect.capacity}")
    private int redirectCapacity;
    @Value("${app.rate-limit.redirect.refill-tokens}")
    private int redirectRefillTokens;
    @Value("${app.rate-limit.redirect.refill-period-seconds}")
    private int redirectRefillPeriod;

    @GetMapping("/{shortCode:[a-zA-Z0-9_-]{1,20}}")
    @Operation(summary = "Redirect to the original URL", description = "Redis lookup first, DB fallback, HTTP 302 to the destination.")
    public ResponseEntity<Void> redirect(@PathVariable String shortCode, HttpServletRequest request) {

        String clientKey = "ratelimit:redirect:" + clientIp(request);
        if (!rateLimiterService.tryConsume(clientKey, redirectCapacity, redirectRefillTokens, redirectRefillPeriod)) {
            throw new RateLimitExceededException("Too many requests. Please slow down.");
        }

        String longUrl = redirectService.resolve(shortCode, request);

        // 302 Found (temporary redirect) rather than 301: a shortener may
        // deactivate/expire/repoint a code, so we don't want browsers or
        // intermediate caches permanently memoizing the redirect target.
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(longUrl))
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .build();
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
