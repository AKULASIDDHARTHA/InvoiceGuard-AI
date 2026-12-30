package com.invoiceguard.dto;

import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.ValidationSeverity;

import java.time.LocalDateTime;

/**
 * Client-safe response DTO representing a persisted validation issue.
 */
public class ValidationIssueResponseDto {

    private Long id;
    private String fieldName;
    private String issueCode;
    private String message;
    private ValidationSeverity severity;
    private boolean resolved;
    private String acknowledgedBy;
    private String acknowledgementReason;
    private LocalDateTime acknowledgedAt;
    private LocalDateTime createdAt;

    public ValidationIssueResponseDto() {
    }

    public static ValidationIssueResponseDto fromEntity(ValidationIssue issue) {
        ValidationIssueResponseDto dto = new ValidationIssueResponseDto();
        dto.setId(issue.getId());
        dto.setFieldName(issue.getFieldName());
        dto.setIssueCode(issue.getIssueCode());
        dto.setMessage(issue.getMessage());
        dto.setSeverity(issue.getSeverity());
        dto.setResolved(issue.isResolved());
        dto.setAcknowledgedBy(issue.getAcknowledgedBy());
        dto.setAcknowledgementReason(issue.getAcknowledgementReason());
        dto.setAcknowledgedAt(issue.getAcknowledgedAt());
        dto.setCreatedAt(issue.getCreatedAt());
        return dto;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getFieldName() {
        return fieldName;
    }

    public void setFieldName(String fieldName) {
        this.fieldName = fieldName;
    }

    public String getIssueCode() {
        return issueCode;
    }

    public void setIssueCode(String issueCode) {
        this.issueCode = issueCode;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public ValidationSeverity getSeverity() {
        return severity;
    }

    public void setSeverity(ValidationSeverity severity) {
        this.severity = severity;
    }

    public boolean isResolved() {
        return resolved;
    }

    public void setResolved(boolean resolved) {
        this.resolved = resolved;
    }

    public String getAcknowledgedBy() {
        return acknowledgedBy;
    }

    public void setAcknowledgedBy(String acknowledgedBy) {
        this.acknowledgedBy = acknowledgedBy;
    }

    public String getAcknowledgementReason() {
        return acknowledgementReason;
    }

    public void setAcknowledgementReason(String acknowledgementReason) {
        this.acknowledgementReason = acknowledgementReason;
    }

    public LocalDateTime getAcknowledgedAt() {
        return acknowledgedAt;
    }

    public void setAcknowledgedAt(LocalDateTime acknowledgedAt) {
        this.acknowledgedAt = acknowledgedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
