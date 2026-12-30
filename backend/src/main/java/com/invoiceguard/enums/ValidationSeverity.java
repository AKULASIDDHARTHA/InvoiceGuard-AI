package com.invoiceguard.enums;

/**
 * Severity level for issues detected during invoice extraction or validation.
 * Stored as text in the database using @Enumerated(EnumType.STRING).
 */
public enum ValidationSeverity {
    INFO,
    WARNING,
    ERROR
}
