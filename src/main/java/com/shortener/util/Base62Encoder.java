package com.shortener.util;

import java.security.SecureRandom;

/**
 * Base62 utilities for short code generation.
 *
 * Two strategies are exposed:
 *  1. {@link #encode(long)} - deterministic encoding of a number (e.g. the
 *     Snowflake ID) into Base62. Useful if you ever want codes to be
 *     derivable/reversible.
 *  2. {@link #randomCode(int)} - cryptographically random fixed-length
 *     Base62 string. This is what {@code UrlShortenerService} uses by
 *     default for the standard 7-character short code, because random
 *     codes don't leak creation order/volume the way an encoded sequential
 *     ID would (an attacker could otherwise enumerate short_url IDs by
 *     decoding codes and guessing neighbours).
 *
 * 62^7 ≈ 3.5 trillion possible codes - collision probability at millions of
 * URLs is negligible, and the DB unique index + retry-on-conflict in the
 * service layer is the real safety net regardless.
 */
public final class Base62Encoder {

    private static final String ALPHABET =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int BASE = ALPHABET.length();
    private static final SecureRandom RANDOM = new SecureRandom();

    private Base62Encoder() {
    }

    public static String encode(long value) {
        if (value == 0) {
            return String.valueOf(ALPHABET.charAt(0));
        }
        StringBuilder sb = new StringBuilder();
        long v = value;
        while (v > 0) {
            sb.append(ALPHABET.charAt((int) (v % BASE)));
            v /= BASE;
        }
        return sb.reverse().toString();
    }

    public static String randomCode(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(BASE)));
        }
        return sb.toString();
    }
}
