package com.invoiceguard.dto;

import com.invoiceguard.enums.InvoiceStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Summary response DTO returned by validation endpoints and included in invoice details.
 */
public class ValidationResultDto {

    private Long invoiceId;
    private InvoiceStatus status;
    private long errorCount;
    private long warningCount;
    private long infoCount;
    private boolean readyForApproval;
    private List<ValidationIssueResponseDto> validationIssues = new ArrayList<>();
    private BigDecimal calculatedSubtotal;
    private BigDecimal calculatedGrandTotal;

    public ValidationResultDto() {
    }

    public Long getInvoiceId() {
        return invoiceId;
    }

    public void setInvoiceId(Long invoiceId) {
        this.invoiceId = invoiceId;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public void setStatus(InvoiceStatus status) {
        this.status = status;
    }

    public long getErrorCount() {
        return errorCount;
    }

    public void setErrorCount(long errorCount) {
        this.errorCount = errorCount;
    }

    public long getWarningCount() {
        return warningCount;
    }

    public void setWarningCount(long warningCount) {
        this.warningCount = warningCount;
    }

    public long getInfoCount() {
        return infoCount;
    }

    public void setInfoCount(long infoCount) {
        this.infoCount = infoCount;
    }

    public boolean isReadyForApproval() {
        return readyForApproval;
    }

    public void setReadyForApproval(boolean readyForApproval) {
        this.readyForApproval = readyForApproval;
    }

    public List<ValidationIssueResponseDto> getValidationIssues() {
        return validationIssues;
    }

    public void setValidationIssues(List<ValidationIssueResponseDto> validationIssues) {
        this.validationIssues = validationIssues != null ? validationIssues : new ArrayList<>();
    }

    public BigDecimal getCalculatedSubtotal() {
        return calculatedSubtotal;
    }

    public void setCalculatedSubtotal(BigDecimal calculatedSubtotal) {
        this.calculatedSubtotal = calculatedSubtotal;
    }

    public BigDecimal getCalculatedGrandTotal() {
        return calculatedGrandTotal;
    }

    public void setCalculatedGrandTotal(BigDecimal calculatedGrandTotal) {
        this.calculatedGrandTotal = calculatedGrandTotal;
    }
}
