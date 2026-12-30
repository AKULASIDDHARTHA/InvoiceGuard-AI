package com.invoiceguard.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Request DTO for rejecting an invoice with a mandatory nonblank reason.
 */
public class InvoiceRejectionRequestDto {

    @NotBlank(message = "Rejection reason is required.")
    private String reason;

    @NotNull(message = "Invoice version is required for optimistic concurrency control.")
    private Long version;

    public InvoiceRejectionRequestDto() {
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
