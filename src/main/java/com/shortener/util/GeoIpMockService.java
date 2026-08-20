package com.shortener.util;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Mock GeoIP resolver.
 *
 * A real deployment would call MaxMind GeoLite2 / a GeoIP HTTP service here,
 * keyed by the request's source IP. That's out of scope for this exercise
 * (and would need a licensed database), so this returns a plausible-looking
 * country code deterministically-ish based on the input so tests/demos are
 * stable-ish without pulling in an external dependency.
 *
 * Swap this implementation for a real GeoIP client behind the same
 * interface-shaped method and nothing else in the analytics pipeline changes.
 */
@Component
public class GeoIpMockService {

    private static final List<String> COUNTRY_POOL =
            List.of("US", "IN", "GB", "DE", "BR", "JP", "CA", "AU", "FR", "SG");

    public String resolveCountry(String ipAddress) {
        if (ipAddress == null || ipAddress.isBlank()) {
            return "XX"; // unknown
        }
        int idx = Math.abs(ipAddress.hashCode()) % COUNTRY_POOL.size();
        return COUNTRY_POOL.get(idx);
    }

    /** Exposed for scenarios with no request context (e.g. batch backfills). */
    public String randomCountry() {
        return COUNTRY_POOL.get(ThreadLocalRandom.current().nextInt(COUNTRY_POOL.size()));
    }
}
