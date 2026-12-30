package com.invoiceguard.exception;

/**
 * Thrown when an operation is not permitted for an invoice's current status
 * (for example, retrying extraction on an APPROVED or DUPLICATE invoice).
 */
public class InvalidInvoiceStateException extends RuntimeException {

    public InvalidInvoiceStateException(String message) {
        super(message);
    }
}
