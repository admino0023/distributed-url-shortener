package com.shortener.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * A shortened URL mapping. {@code shortCode} is the hottest read key in the
 * whole system (every redirect looks it up), so it's uniquely indexed at the
 * DB level and is the Redis cache key as well.
 *
 * {@code version} backs JPA optimistic locking: concurrent updates (e.g. two
 * nodes racing to flush a batched click_count increment) fail fast with
 * {@link jakarta.persistence.OptimisticLockException} instead of silently
 * losing an update.
 */
@Entity
@Table(name = "short_url")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ShortUrl {

    @Id
    private Long id; // Snowflake-generated

    @Column(name = "short_code", nullable = false, length = 20)
    private String shortCode;

    @Column(name = "long_url", nullable = false, columnDefinition = "TEXT")
    private String longUrl;

    /** Nullable - anonymous URL creation is allowed; owner is null in that case. */
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "is_custom_alias", nullable = false)
    @Builder.Default
    private boolean customAlias = false;

    @Column(name = "click_count", nullable = false)
    @Builder.Default
    private long clickCount = 0L;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    @Builder.Default
    private Instant updatedAt = Instant.now();

    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    public boolean isExpired() {
        return expiresAt != null && Instant.now().isAfter(expiresAt);
    }

    /** Whether this URL should currently resolve for redirects/analytics. */
    public boolean isResolvable() {
        return active && !isExpired();
    }
}
