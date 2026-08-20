package com.shortener.service;

import com.shortener.cache.UrlCacheService;
import com.shortener.dto.CreateUrlRequest;
import com.shortener.dto.PageResponse;
import com.shortener.dto.UrlResponse;
import com.shortener.entity.ShortUrl;
import com.shortener.exception.DuplicateAliasException;
import com.shortener.exception.ResourceNotFoundException;
import com.shortener.exception.UnauthorizedAccessException;
import com.shortener.repository.ShortUrlRepository;
import com.shortener.util.Base62Encoder;
import com.shortener.util.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class UrlShortenerService {

    private static final int MAX_GENERATION_RETRIES = 5;

    private final ShortUrlRepository shortUrlRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final UrlCacheService urlCacheService;

    @Value("${app.shortcode.length}")
    private int shortCodeLength;

    @Value("${app.base-url}")
    private String baseUrl;

    /**
     * Creates a short URL. Handles three concerns beyond the happy path:
     *  - Idempotency: if the caller supplied an idempotencyKey and already
     *    used it, return the existing row instead of creating a duplicate
     *    (protects against client retries after a timed-out response).
     *  - Custom alias collisions surface as 409 Conflict.
     *  - Random-code collisions (astronomically rare at 62^7, but possible)
     *    are retried a bounded number of times rather than trusted blindly.
     */
    @Transactional
    public UrlResponse createShortUrl(CreateUrlRequest request, Long userId) {

        if (userId != null && request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            var existing = shortUrlRepository.findByUserIdAndIdempotencyKey(userId, request.idempotencyKey());
            if (existing.isPresent()) {
                log.info("Idempotent replay for user={} key={}", userId, request.idempotencyKey());
                return UrlResponse.from(existing.get(), baseUrl);
            }
        }

        String shortCode;
        boolean isCustom = request.customAlias() != null && !request.customAlias().isBlank();

        if (isCustom) {
            shortCode = request.customAlias();
            if (shortUrlRepository.existsByShortCode(shortCode)) {
                throw new DuplicateAliasException("Alias '" + shortCode + "' is already taken");
            }
        } else {
            shortCode = generateUniqueCode();
        }

        ShortUrl entity = ShortUrl.builder()
                .id(idGenerator.nextId())
                .shortCode(shortCode)
                .longUrl(request.longUrl())
                .userId(userId)
                .customAlias(isCustom)
                .expiresAt(request.expiresAt())
                .idempotencyKey(userId != null ? request.idempotencyKey() : null)
                .build();

        try {
            shortUrlRepository.save(entity);
        } catch (DataIntegrityViolationException e) {
            // Unique constraint race: two concurrent requests picked the same
            // custom alias, or (vanishingly rarely) the same random code.
            throw new DuplicateAliasException("Alias '" + shortCode + "' is already taken");
        }

        // Warm the cache immediately so the very first redirect is a cache hit,
        // not a guaranteed-miss followed by a DB read.
        urlCacheService.warmUp(shortCode, request.longUrl());

        return UrlResponse.from(entity, baseUrl);
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < MAX_GENERATION_RETRIES; attempt++) {
            String candidate = Base62Encoder.randomCode(shortCodeLength);
            if (!shortUrlRepository.existsByShortCode(candidate)) {
                return candidate;
            }
            log.warn("Short code collision on attempt {}: {}", attempt, candidate);
        }
        throw new IllegalStateException("Failed to generate a unique short code after "
                + MAX_GENERATION_RETRIES + " attempts");
    }

    @Transactional(readOnly = true)
    public PageResponse<UrlResponse> listUrls(Long userId, String search, Pageable pageable) {
        Page<ShortUrl> page = (search == null || search.isBlank())
                ? shortUrlRepository.findByUserId(userId, pageable)
                : shortUrlRepository.searchByUserId(userId, search, pageable);

        return PageResponse.from(page.map(entity -> UrlResponse.from(entity, baseUrl)));
    }

    @Transactional
    public void deleteUrl(Long shortUrlId, Long userId) {
        ShortUrl entity = shortUrlRepository.findById(shortUrlId)
                .orElseThrow(() -> new ResourceNotFoundException("Short URL not found: " + shortUrlId));

        if (entity.getUserId() == null || !entity.getUserId().equals(userId)) {
            throw new UnauthorizedAccessException("You do not own this short URL");
        }

        shortUrlRepository.delete(entity);
        urlCacheService.evict(entity.getShortCode());
    }
}
