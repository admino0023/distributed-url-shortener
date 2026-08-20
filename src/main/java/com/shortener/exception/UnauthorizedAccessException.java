package com.shortener.exception;

/** Thrown when a user tries to act on a ShortUrl they don't own. */
public class UnauthorizedAccessException extends RuntimeException {
    public UnauthorizedAccessException(String message) {
        super(message);
    }
}
