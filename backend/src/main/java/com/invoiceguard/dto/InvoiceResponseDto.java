package com.invoiceguard.dto;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.InvoiceStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Response DTO returned by invoice API endpoints.
 * Internal storage paths (filePath) and hashes are intentionally excluded.
 */
public class InvoiceResponseDto {

    private Long id;
    private String originalFileName;
    private InvoiceStatus status;
    private boolean duplicateDetected;
    private Long duplicateOfInvoiceId;
    private String message;
    private String vendorName;
    private String invoiceNumber;
    private LocalDate invoiceDate;
    private LocalDate dueDate;
    private String currency;
    private BigDecimal subtotal;
    private BigDecimal taxAmount;
    private BigDecimal discountAmount;
    private BigDecimal totalAmount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime approvedAt;
    private Long version;
    private List<LineItemResponseDto> lineItems = new ArrayList<>();
    private List<ValidationIssueResponseDto> validationIssues = new ArrayList<>();
    private ValidationResultDto validationResult;

    public InvoiceResponseDto() {
    }

    /**
     * Converts an Invoice entity into a client-safe response DTO.
     */
    public static InvoiceResponseDto fromEntity(
            Invoice invoice,
            boolean duplicateDetected,
            Long duplicateOfInvoiceId,
            String message
    ) {
        InvoiceResponseDto dto = new InvoiceResponseDto();
        dto.setId(invoice.getId());
        dto.setOriginalFileName(invoice.getOriginalFileName());
        dto.setStatus(invoice.getStatus());
        dto.setDuplicateDetected(duplicateDetected);
        dto.setDuplicateOfInvoiceId(duplicateOfInvoiceId);
        dto.setMessage(message);
        dto.setVendorName(invoice.getVendorName());
        dto.setInvoiceNumber(invoice.getInvoiceNumber());
        dto.setInvoiceDate(invoice.getInvoiceDate());
        dto.setDueDate(invoice.getDueDate());
        dto.setCurrency(invoice.getCurrency());
        dto.setSubtotal(invoice.getSubtotal());
        dto.setTaxAmount(invoice.getTaxAmount());
        dto.setDiscountAmount(invoice.getDiscountAmount());
        dto.setTotalAmount(invoice.getTotalAmount());
        dto.setCreatedAt(invoice.getCreatedAt());
        dto.setUpdatedAt(invoice.getUpdatedAt());
        dto.setApprovedAt(invoice.getApprovedAt());
        dto.setVersion(invoice.getVersion());
        return dto;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getOriginalFileName() {
        return originalFileName;
    }

    public void setOriginalFileName(String originalFileName) {
        this.originalFileName = originalFileName;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public void setStatus(InvoiceStatus status) {
        this.status = status;
    }

    public boolean isDuplicateDetected() {
        return duplicateDetected;
    }

    public void setDuplicateDetected(boolean duplicateDetected) {
        this.duplicateDetected = duplicateDetected;
    }

    public Long getDuplicateOfInvoiceId() {
        return duplicateOfInvoiceId;
    }

    public void setDuplicateOfInvoiceId(Long duplicateOfInvoiceId) {
        this.duplicateOfInvoiceId = duplicateOfInvoiceId;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getVendorName() {
        return vendorName;
    }

    public void setVendorName(String vendorName) {
        this.vendorName = vendorName;
    }

    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    public void setInvoiceNumber(String invoiceNumber) {
        this.invoiceNumber = invoiceNumber;
    }

    public LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    public void setInvoiceDate(LocalDate invoiceDate) {
        this.invoiceDate = invoiceDate;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public BigDecimal getSubtotal() {
        return subtotal;
    }

    public void setSubtotal(BigDecimal subtotal) {
        this.subtotal = subtotal;
    }

    public BigDecimal getTaxAmount() {
        return taxAmount;
    }

    public void setTaxAmount(BigDecimal taxAmount) {
        this.taxAmount = taxAmount;
    }

    public BigDecimal getDiscountAmount() {
        return discountAmount;
    }

    public void setDiscountAmount(BigDecimal discountAmount) {
        this.discountAmount = discountAmount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public LocalDateTime getApprovedAt() {
        return approvedAt;
    }

    public void setApprovedAt(LocalDateTime approvedAt) {
        this.approvedAt = approvedAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public List<LineItemResponseDto> getLineItems() {
        return lineItems;
    }

    public void setLineItems(List<LineItemResponseDto> lineItems) {
        this.lineItems = lineItems != null ? lineItems : new ArrayList<>();
    }

    public List<ValidationIssueResponseDto> getValidationIssues() {
        return validationIssues;
    }

    public void setValidationIssues(List<ValidationIssueResponseDto> validationIssues) {
        this.validationIssues = validationIssues != null ? validationIssues : new ArrayList<>();
    }

    public ValidationResultDto getValidationResult() {
        return validationResult;
    }

    public void setValidationResult(ValidationResultDto validationResult) {
        this.validationResult = validationResult;
    }
}
