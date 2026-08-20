package com.shortener.controller;

import com.shortener.cache.RateLimiterService;
import com.shortener.dto.CreateUrlRequest;
import com.shortener.dto.PageResponse;
import com.shortener.dto.UrlResponse;
import com.shortener.entity.User;
import com.shortener.exception.RateLimitExceededException;
import com.shortener.service.UrlShortenerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/urls")
@RequiredArgsConstructor
@Tag(name = "URL Shortening", description = "Create, list, search, and delete short URLs")
public class UrlController {

    private final UrlShortenerService urlShortenerService;
    private final RateLimiterService rateLimiterService;

    @Value("${app.rate-limit.create-url.capacity}")
    private int createCapacity;
    @Value("${app.rate-limit.create-url.refill-tokens}")
    private int createRefillTokens;
    @Value("${app.rate-limit.create-url.refill-period-seconds}")
    private int createRefillPeriod;

    @PostMapping
    @Operation(summary = "Shorten a URL", description = "Creates a short URL. Supports optional custom alias, " +
            "expiration date, and an idempotency key to safely retry on client-side timeouts.")
    public ResponseEntity<UrlResponse> createShortUrl(
            @Valid @RequestBody CreateUrlRequest request,
            @AuthenticationPrincipal User user
    ) {
        Long userId = user != null ? user.getId() : null;
        String bucketKey = "ratelimit:create:" + (userId != null ? "user:" + userId : "anon");

        if (!rateLimiterService.tryConsume(bucketKey, createCapacity, createRefillTokens, createRefillPeriod)) {
            throw new RateLimitExceededException("Rate limit exceeded for URL creation. Try again shortly.");
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(urlShortenerService.createShortUrl(request, userId));
    }

    @GetMapping
    @Operation(summary = "List the current user's short URLs", description = "Paginated, optionally filtered by search term against the long URL or short code.")
    public ResponseEntity<PageResponse<UrlResponse>> listUrls(
            @AuthenticationPrincipal User user,
            @RequestParam(required = false) String search,
            Pageable pageable
    ) {
        return ResponseEntity.ok(urlShortenerService.listUrls(user.getId(), search, pageable));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a short URL", description = "Only the owner may delete their URL.")
    public ResponseEntity<Void> deleteUrl(
            @PathVariable Long id,
            @AuthenticationPrincipal User user
    ) {
        urlShortenerService.deleteUrl(id, user.getId());
        return ResponseEntity.noContent().build();
    }
}
