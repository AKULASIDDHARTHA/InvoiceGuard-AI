package com.invoiceguard.exception;

/**
 * Thrown when an approval or review action cannot proceed due to unresolved
 * validation errors, unacknowledged warnings, or missing required identifiers (HTTP 422).
 */
public class InvoiceValidationException extends RuntimeException {

    public InvoiceValidationException(String message) {
        super(message);
    }
}
