package com.shortener.dto;

public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresInMs,
        String username
) {
    public static AuthResponse of(String token, long expiresInMs, String username) {
        return new AuthResponse(token, "Bearer", expiresInMs, username);
    }
}
