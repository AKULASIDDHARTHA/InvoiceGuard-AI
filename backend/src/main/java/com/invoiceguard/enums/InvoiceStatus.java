package com.invoiceguard.enums;

/**
 * Represents the lifecycle state of an invoice in InvoiceGuard AI.
 * Stored as text in the database using @Enumerated(EnumType.STRING).
 */
public enum InvoiceStatus {
    UPLOADED,
    PROCESSING,
    NEEDS_REVIEW,
    READY_FOR_APPROVAL,
    APPROVED,
    REJECTED,
    DUPLICATE,
    EXTRACTION_FAILED
}
