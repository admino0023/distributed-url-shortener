package com.shortener.dto;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public record CreateUrlRequest(

        @NotBlank
        @Size(max = 2048, message = "URL is too long")
        @Pattern(
                regexp = "^https?://.+",
                message = "URL must start with http:// or https://"
        )
        String longUrl,

        /** Optional. If absent, a random 7-char Base62 code is generated. */
        @Pattern(regexp = "^[a-zA-Z0-9_-]{3,20}$", message = "alias must be 3-20 alphanumeric/underscore/hyphen characters")
        String customAlias,

        /** Optional expiration; must be in the future if provided. */
        @Future(message = "expiresAt must be in the future")
        Instant expiresAt,

        /**
         * Optional client-supplied idempotency key. Retrying the same create
         * request (e.g. after a network timeout) with the same key returns the
         * original URL instead of creating a duplicate.
         */
        @Size(max = 64)
        String idempotencyKey
) {
}
