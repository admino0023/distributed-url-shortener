package com.shortener.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Produces a salted, one-way hash of (IP + User-Agent) used solely to
 * approximate "unique visitors" per short URL, without ever persisting a raw
 * IP address. The salt is server-side only, so the hash can't be reversed to
 * recover the IP even if the click_event table leaks.
 */
@Component
public class VisitorHasher {

    private final String salt;

    public VisitorHasher(@Value("${app.jwt.secret}") String salt) {
        // Reuses the app secret as HMAC-style salt material; a dedicated
        // secret would be cleaner in a real deployment but this avoids
        // adding another required env var for this exercise.
        this.salt = salt;
    }

    public String hash(String ipAddress, String userAgent) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String raw = salt + "|" + safe(ipAddress) + "|" + safe(userAgent);
            byte[] hashed = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }
}
