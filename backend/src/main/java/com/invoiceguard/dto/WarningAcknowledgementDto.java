package com.invoiceguard.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Request DTO used by a clerk to explicitly acknowledge a reviewable warning
 * after verifying the original invoice document.
 */
public class WarningAcknowledgementDto {

    @NotBlank(message = "Acknowledgement reason is required.")
    private String reason;

    @NotNull(message = "Invoice version is required for optimistic concurrency control.")
    private Long version;

    public WarningAcknowledgementDto() {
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
