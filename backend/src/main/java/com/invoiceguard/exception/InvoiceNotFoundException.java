package com.invoiceguard.exception;

/**
 * Thrown when an invoice with the requested ID does not exist.
 */
public class InvoiceNotFoundException extends RuntimeException {

    public InvoiceNotFoundException(Long id) {
        super("Invoice not found with id: " + id);
    }
}
