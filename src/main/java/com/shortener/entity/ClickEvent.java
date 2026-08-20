package com.shortener.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * One row per redirect. Append-only and write-heavy - this is deliberately
 * denormalized (no FK object graph loaded, just the short_url_id) so writes
 * stay cheap under load. Reads are aggregated in {@code AnalyticsService}.
 *
 * Note: we never store raw IP addresses (PII). {@code visitorHash} is a
 * salted SHA-256 of IP + User-Agent, used only to approximate "unique
 * visitors" without retaining anything personally identifying.
 */
@Entity
@Table(name = "click_event")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClickEvent {

    @Id
    private Long id; // Snowflake-generated

    @Column(name = "short_url_id", nullable = false)
    private Long shortUrlId;

    @Column(name = "clicked_at", nullable = false)
    @Builder.Default
    private Instant clickedAt = Instant.now();

    @Column(name = "visitor_hash", nullable = false, length = 64)
    private String visitorHash;

    @Column(length = 50)
    private String browser;

    @Column(length = 50)
    private String os;

    @Column(length = 50)
    private String device;

    @Column(length = 2)
    private String country;

    @Column(length = 512)
    private String referrer;
}
