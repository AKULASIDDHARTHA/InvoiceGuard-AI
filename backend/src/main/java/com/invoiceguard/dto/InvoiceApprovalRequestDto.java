package com.invoiceguard.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Request DTO for approving an invoice ready for approval.
 */
public class InvoiceApprovalRequestDto {

    @NotNull(message = "Invoice version is required for optimistic concurrency control.")
    private Long version;

    public InvoiceApprovalRequestDto() {
    }

    public InvoiceApprovalRequestDto(Long version) {
        this.version = version;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
