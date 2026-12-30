package com.invoiceguard.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when Gemini AI invoice extraction fails (API errors, missing key,
 * rate limits, timeouts, invalid JSON, or unreadable document).
 */
public class ExtractionException extends RuntimeException {

    private final HttpStatus status;

    public ExtractionException(String message) {
        this(message, HttpStatus.BAD_GATEWAY);
    }

    public ExtractionException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public ExtractionException(String message, HttpStatus status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
