package com.invoiceguard.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an uploaded file fails validation (empty, invalid name,
 * oversized, unsupported extension, or mismatched file content).
 */
public class InvalidFileException extends RuntimeException {

    private final HttpStatus status;

    public InvalidFileException(String message) {
        this(message, HttpStatus.BAD_REQUEST);
    }

    public InvalidFileException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
