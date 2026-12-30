package com.invoiceguard.service;

import com.invoiceguard.dto.InvoiceApprovalRequestDto;
import com.invoiceguard.dto.InvoiceRejectionRequestDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.LineItemResponseDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.exception.InvalidInvoiceStateException;
import com.invoiceguard.exception.InvoiceNotFoundException;
import com.invoiceguard.exception.InvoiceValidationException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.util.NormalizationUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Handles explicit human approval and rejection decisions with optimistic locking
 * and database-level duplicate approval protection.
 *
 * Approval records the clerk's decision only — it never initiates or simulates payments.
 * Authentication is not implemented yet; actions use {@code app.demo-clerk-identity}.
 */
@Service
public class InvoiceApprovalService {

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final AuditLogRepository auditLogRepository;
    private final InvoiceValidationService invoiceValidationService;
    private final Clock clock;
    private final String demoClerkIdentity;

    public InvoiceApprovalService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            AuditLogRepository auditLogRepository,
            InvoiceValidationService invoiceValidationService,
            Clock clock,
            @Value("${app.demo-clerk-identity:demo-clerk}") String demoClerkIdentity
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.auditLogRepository = auditLogRepository;
        this.invoiceValidationService = invoiceValidationService;
        this.clock = clock;
        this.demoClerkIdentity = demoClerkIdentity;
    }

    /**
     * Approves an invoice that is READY_FOR_APPROVAL after revalidating all checks,
     * verifying non-blank normalized business identifiers, checking optimistic locking version,
     * and guarding against duplicate approved invoices at both service and PostgreSQL levels.
     */
    @Transactional
    public InvoiceResponseDto approveInvoice(Long invoiceId, InvoiceApprovalRequestDto request) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

        if (invoice.getStatus() == InvoiceStatus.APPROVED) {
            throw new InvalidInvoiceStateException("Invoice is already approved.");
        }
        if (invoice.getStatus() == InvoiceStatus.REJECTED) {
            throw new InvalidInvoiceStateException("Cannot approve a rejected invoice.");
        }
        if (invoice.getStatus() == InvoiceStatus.DUPLICATE) {
            throw new InvalidInvoiceStateException("Cannot approve a duplicate invoice.");
        }
        if (invoice.getStatus() != InvoiceStatus.READY_FOR_APPROVAL) {
            throw new InvalidInvoiceStateException(
                    "Only invoices with status READY_FOR_APPROVAL can be approved (current status: "
                            + invoice.getStatus() + ")."
            );
        }

        ensureVersionMatches(invoice, request.getVersion());

        // Rerun deterministic validation immediately before approval (joins current transaction)
        ValidationResultDto validationResult = invoiceValidationService.validateInvoice(invoiceId);
        if (validationResult.getStatus() == InvoiceStatus.DUPLICATE) {
            throw new InvalidInvoiceStateException(
                    "Cannot approve invoice because another approved invoice matches its vendor and invoice number."
            );
        }
        if (validationResult.getErrorCount() > 0 || validationResult.getWarningCount() > 0
                || validationResult.getStatus() != InvoiceStatus.READY_FOR_APPROVAL) {
            throw new InvoiceValidationException(
                    "Invoice cannot be approved with " + validationResult.getErrorCount()
                            + " unresolved error(s) and " + validationResult.getWarningCount()
                            + " unacknowledged warning(s)."
            );
        }

        // Enforce non-blank normalized vendor name and invoice number before approving
        String normalizedVendor = NormalizationUtil.normalizeVendorName(invoice.getVendorName());
        String normalizedInvoiceNumber = NormalizationUtil.normalizeInvoiceNumber(invoice.getInvoiceNumber());
        if (normalizedVendor == null || normalizedInvoiceNumber == null) {
            throw new InvoiceValidationException(
                    "Valid non-blank vendor name and invoice number are required before approval."
            );
        }

        // Application-level duplicate check (backed by PostgreSQL partial unique index)
        if (invoiceRepository.existsApprovedDuplicate(normalizedVendor, normalizedInvoiceNumber, invoiceId)) {
            throw new InvalidInvoiceStateException(
                    "Another invoice with the same vendor and invoice number has already been approved."
            );
        }

        String previousStatus = invoice.getStatus().name();
        invoice.setNormalizedVendorName(normalizedVendor);
        invoice.setNormalizedInvoiceNumber(normalizedInvoiceNumber);
        invoice.setStatus(InvoiceStatus.APPROVED);
        invoice.setApprovedAt(LocalDateTime.now(clock));

        Invoice savedInvoice;
        try {
            // Flush immediately so optimistic lock or PostgreSQL partial unique index violations
            // roll back the entire transaction (including validation & approval audit logs).
            savedInvoice = invoiceRepository.saveAndFlush(invoice);

            AuditLog auditLog = new AuditLog();
            auditLog.setInvoice(savedInvoice);
            auditLog.setAction("APPROVED");
            auditLog.setFieldName("status");
            auditLog.setOldValue(previousStatus);
            auditLog.setNewValue(InvoiceStatus.APPROVED.name());
            auditLog.setPerformedBy(demoClerkIdentity);
            auditLogRepository.saveAndFlush(auditLog);
        } catch (DataIntegrityViolationException ex) {
            // Rethrow RuntimeException so Spring marks the transaction rollback-only cleanly
            throw new InvalidInvoiceStateException(
                    "Another invoice with the same vendor and invoice number has already been approved."
            );
        } catch (ObjectOptimisticLockingFailureException ex) {
            throw new InvalidInvoiceStateException(
                    "Invoice was modified by another clerk. Please reload and retry approval."
            );
        }

        InvoiceResponseDto response = InvoiceResponseDto.fromEntity(
                savedInvoice,
                false,
                null,
                "Invoice approved successfully."
        );
        response.setLineItems(invoiceItemRepository.findByInvoiceId(invoiceId).stream()
                .map(LineItemResponseDto::fromEntity)
                .toList());
        response.setValidationIssues(validationResult.getValidationIssues());
        response.setValidationResult(validationResult);
        return response;
    }

    /**
     * Rejects a non-approved invoice with a mandatory non-blank reason and records it in audit history.
     */
    @Transactional
    public InvoiceResponseDto rejectInvoice(Long invoiceId, InvoiceRejectionRequestDto request) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

        String reason = NormalizationUtil.trimToNull(request.getReason());
        if (reason == null) {
            throw new IllegalArgumentException("Rejection reason is required.");
        }

        if (invoice.getStatus() == InvoiceStatus.APPROVED) {
            throw new InvalidInvoiceStateException("Cannot reject an already approved invoice.");
        }
        if (invoice.getStatus() == InvoiceStatus.REJECTED) {
            throw new InvalidInvoiceStateException("Invoice is already rejected.");
        }
        if (invoice.getStatus() == InvoiceStatus.PROCESSING) {
            throw new InvalidInvoiceStateException("Cannot reject an invoice while extraction is in progress.");
        }

        ensureVersionMatches(invoice, request.getVersion());

        String previousStatus = invoice.getStatus() != null ? invoice.getStatus().name() : null;
        invoice.setStatus(InvoiceStatus.REJECTED);

        Invoice savedInvoice;
        try {
            savedInvoice = invoiceRepository.saveAndFlush(invoice);
        } catch (ObjectOptimisticLockingFailureException ex) {
            throw new InvalidInvoiceStateException(
                    "Invoice was modified by another clerk. Please reload and retry rejection."
            );
        }

        AuditLog auditLog = new AuditLog();
        auditLog.setInvoice(savedInvoice);
        auditLog.setAction("REJECTED");
        auditLog.setFieldName("status");
        auditLog.setOldValue(previousStatus);
        auditLog.setNewValue("REJECTED: " + reason);
        auditLog.setPerformedBy(demoClerkIdentity);
        auditLogRepository.saveAndFlush(auditLog);

        InvoiceResponseDto response = InvoiceResponseDto.fromEntity(
                savedInvoice,
                false,
                null,
                "Invoice rejected: " + reason
        );
        response.setLineItems(invoiceItemRepository.findByInvoiceId(invoiceId).stream()
                .map(LineItemResponseDto::fromEntity)
                .toList());
        return response;
    }

    private void ensureVersionMatches(Invoice invoice, Long requestVersion) {
        if (requestVersion == null) {
            throw new IllegalArgumentException("Invoice version is required for optimistic concurrency control.");
        }
        if (invoice.getVersion() != null && !Objects.equals(invoice.getVersion(), requestVersion)) {
            throw new InvalidInvoiceStateException(
                    "Invoice was modified by another reviewer. Please reload and retry with the latest version."
            );
        }
    }
}
