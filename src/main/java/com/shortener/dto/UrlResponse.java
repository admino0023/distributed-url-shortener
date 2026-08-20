package com.shortener.dto;

import com.shortener.entity.ShortUrl;

import java.time.Instant;

public record UrlResponse(
        Long id,
        String shortCode,
        String shortUrl,
        String longUrl,
        long clickCount,
        boolean active,
        Instant expiresAt,
        Instant createdAt
) {
    public static UrlResponse from(ShortUrl entity, String baseUrl) {
        return new UrlResponse(
                entity.getId(),
                entity.getShortCode(),
                baseUrl + "/" + entity.getShortCode(),
                entity.getLongUrl(),
                entity.getClickCount(),
                entity.isActive() && !entity.isExpired(),
                entity.getExpiresAt(),
                entity.getCreatedAt()
        );
    }
}
