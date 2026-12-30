package com.invoiceguard.service;

import com.invoiceguard.dto.AuditLogResponseDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.InvoiceUpdateDto;
import com.invoiceguard.dto.LineItemResponseDto;
import com.invoiceguard.dto.LineItemUpdateDto;
import com.invoiceguard.dto.ValidationIssueResponseDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.dto.WarningAcknowledgementDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.enums.ValidationSeverity;
import com.invoiceguard.exception.InvalidInvoiceStateException;
import com.invoiceguard.exception.InvoiceNotFoundException;
import com.invoiceguard.exception.InvoiceValidationException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.ValidationIssueRepository;
import com.invoiceguard.util.NormalizationUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Handles human review operations: correcting extracted invoice fields and line items,
 * explicitly acknowledging reviewable warnings, and reading chronological audit history.
 *
 * NOTE: Authentication is not yet implemented. Actions performed through these endpoints
 * are recorded using a clearly labeled demo clerk identity configured via
 * {@code app.demo-clerk-identity} (default: "demo-clerk").
 */
@Service
public class InvoiceReviewService {

    // Issues that can NEVER be dismissed/acknowledged by a clerk — the underlying data must be fixed.
    private static final Set<String> NON_DISMISSIBLE_ISSUE_CODES = Set.of(
            "MISSING_VENDOR",
            "MISSING_INVOICE_NUMBER",
            "MISSING_INVOICE_DATE",
            "MISSING_TOTAL",
            "INVALID_QUANTITY",
            "LINE_ITEM_MISMATCH",
            "SUBTOTAL_MISMATCH",
            "TOTAL_MISMATCH",
            "CONFIRMED_DUPLICATE",
            "EXTRACTION_FAILED"
    );

    private static final Set<String> AI_EXTRACTION_WARNING_CODES = Set.of(
            "MISSING_FIELD",
            "UNCERTAIN_FIELD"
    );

    private static final Set<String> DUPLICATE_WARNING_CODES = Set.of(
            "POSSIBLE_DUPLICATE",
            "DUPLICATE_REVIEW_WARNING"
    );

    private static final Set<InvoiceStatus> NON_EDITABLE_STATUSES = Set.of(
            InvoiceStatus.APPROVED,
            InvoiceStatus.REJECTED,
            InvoiceStatus.PROCESSING
    );

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final ValidationIssueRepository validationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final InvoiceValidationService invoiceValidationService;
    private final Clock clock;
    private final String demoClerkIdentity;

    public InvoiceReviewService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            ValidationIssueRepository validationIssueRepository,
            AuditLogRepository auditLogRepository,
            InvoiceValidationService invoiceValidationService,
            Clock clock,
            @Value("${app.demo-clerk-identity:demo-clerk}") String demoClerkIdentity
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.validationIssueRepository = validationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.invoiceValidationService = invoiceValidationService;
        this.clock = clock;
        this.demoClerkIdentity = demoClerkIdentity;
    }

    /**
     * Applies clerk corrections to an editable invoice, recalculates normalized identifiers,
     * records field-level audit logs, invalidates stale acknowledgements, resolves corrected
     * AI extraction warnings, and automatically reruns deterministic validation.
     */
    @Transactional
    public InvoiceResponseDto updateInvoice(Long invoiceId, InvoiceUpdateDto request) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

        ensureEditable(invoice, "edit");
        ensureVersionMatches(invoice, request.getVersion());

        Set<String> changedFields = new HashSet<>();
        List<AuditLog> changeLogs = new ArrayList<>();

        String newVendorName = NormalizationUtil.trimToNull(request.getVendorName());
        if (trackStringChange(invoice, "vendorName", invoice.getVendorName(), newVendorName, changeLogs)) {
            invoice.setVendorName(newVendorName);
            invoice.setNormalizedVendorName(NormalizationUtil.normalizeVendorName(newVendorName));
            changedFields.add("vendorName");
        }

        String newInvoiceNumber = NormalizationUtil.trimToNull(request.getInvoiceNumber());
        if (trackStringChange(invoice, "invoiceNumber", invoice.getInvoiceNumber(), newInvoiceNumber, changeLogs)) {
            invoice.setInvoiceNumber(newInvoiceNumber);
            invoice.setNormalizedInvoiceNumber(NormalizationUtil.normalizeInvoiceNumber(newInvoiceNumber));
            changedFields.add("invoiceNumber");
        }

        if (trackDateChange(invoice, "invoiceDate", invoice.getInvoiceDate(), request.getInvoiceDate(), changeLogs)) {
            invoice.setInvoiceDate(request.getInvoiceDate());
            changedFields.add("invoiceDate");
        }

        if (trackDateChange(invoice, "dueDate", invoice.getDueDate(), request.getDueDate(), changeLogs)) {
            invoice.setDueDate(request.getDueDate());
            changedFields.add("dueDate");
        }

        String newCurrency = NormalizationUtil.normalizeCurrency(request.getCurrency());
        if (trackStringChange(invoice, "currency", invoice.getCurrency(), newCurrency, changeLogs)) {
            invoice.setCurrency(newCurrency);
            changedFields.add("currency");
        }

        if (trackAmountChange(invoice, "subtotal", invoice.getSubtotal(), request.getSubtotal(), changeLogs)) {
            invoice.setSubtotal(request.getSubtotal());
            changedFields.add("subtotal");
        }

        if (trackAmountChange(invoice, "taxAmount", invoice.getTaxAmount(), request.getTaxAmount(), changeLogs)) {
            invoice.setTaxAmount(request.getTaxAmount());
            changedFields.add("taxAmount");
        }

        if (trackAmountChange(invoice, "discountAmount", invoice.getDiscountAmount(), request.getDiscountAmount(), changeLogs)) {
            invoice.setDiscountAmount(request.getDiscountAmount());
            changedFields.add("discountAmount");
        }

        if (trackAmountChange(invoice, "totalAmount", invoice.getTotalAmount(), request.getTotalAmount(), changeLogs)) {
            invoice.setTotalAmount(request.getTotalAmount());
            changedFields.add("totalAmount");
        }

        boolean lineItemsChanged = false;
        if (request.getLineItems() != null) {
            lineItemsChanged = applyLineItemUpdates(invoice, request.getLineItems(), changeLogs);
            if (lineItemsChanged) {
                changedFields.add("lineItems");
            }
        }

        // Always keep normalized identifiers aligned with current raw values
        invoice.setNormalizedVendorName(NormalizationUtil.normalizeVendorName(invoice.getVendorName()));
        invoice.setNormalizedInvoiceNumber(NormalizationUtil.normalizeInvoiceNumber(invoice.getInvoiceNumber()));

        if (!changedFields.isEmpty()) {
            // Allow manual entry fallback when AI extraction failed:
            // transition EXTRACTION_FAILED -> NEEDS_REVIEW and resolve the old EXTRACTION_FAILED issue
            // so deterministic validation and duplicate checks evaluate the clerk-entered data normally.
            if (invoice.getStatus() == InvoiceStatus.EXTRACTION_FAILED) {
                invoice.setStatus(InvoiceStatus.NEEDS_REVIEW);
                changeLogs.add(createAuditLog(
                        invoice,
                        "MANUAL_ENTRY_SAVED",
                        "status",
                        InvoiceStatus.EXTRACTION_FAILED.name(),
                        InvoiceStatus.NEEDS_REVIEW.name()
                ));
                resolveExtractionFailureIssues(invoiceId);
            }
            reconcileWarningsAfterEdit(invoiceId, changedFields, lineItemsChanged);
        }

        // Force flush so @Version conflicts surface immediately inside this transaction
        Invoice savedInvoice = invoiceRepository.saveAndFlush(invoice);

        if (!changeLogs.isEmpty()) {
            auditLogRepository.saveAll(changeLogs);
        }

        // Automatically rerun the deterministic validation engine
        ValidationResultDto validationResult = invoiceValidationService.validateInvoice(invoiceId);
        List<InvoiceItem> currentItems = invoiceItemRepository.findByInvoiceId(invoiceId);

        String message = changedFields.isEmpty()
                ? "No field changes detected. Validation was rerun."
                : "Invoice updated (" + changedFields.size() + " field group(s) changed) and revalidated.";

        InvoiceResponseDto response = InvoiceResponseDto.fromEntity(
                savedInvoice,
                validationResult.getStatus() == InvoiceStatus.DUPLICATE,
                null,
                message
        );
        response.setLineItems(currentItems.stream().map(LineItemResponseDto::fromEntity).toList());
        response.setValidationIssues(validationResult.getValidationIssues());
        response.setValidationResult(validationResult);
        return response;
    }

    /**
     * Explicitly acknowledges a reviewable WARNING/INFO issue with a mandatory reason.
     * Mathematical errors, missing mandatory fields, confirmed duplicates, and any ERROR-severity
     * issue cannot be dismissed and must be corrected via PUT /api/invoices/{id}.
     */
    @Transactional
    public ValidationResultDto acknowledgeWarning(
            Long invoiceId,
            Long issueId,
            WarningAcknowledgementDto request
    ) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

        ensureEditable(invoice, "acknowledge warnings on");
        ensureVersionMatches(invoice, request.getVersion());

        String reason = NormalizationUtil.trimToNull(request.getReason());
        if (reason == null) {
            throw new IllegalArgumentException("Acknowledgement reason must not be blank.");
        }

        ValidationIssue issue = validationIssueRepository.findById(issueId)
                .filter(existing -> existing.getInvoice() != null
                        && Objects.equals(existing.getInvoice().getId(), invoiceId))
                .orElseThrow(() -> new InvoiceValidationException(
                        "Validation issue " + issueId + " not found for invoice " + invoiceId + "."
                ));

        if (issue.getSeverity() == ValidationSeverity.ERROR
                || NON_DISMISSIBLE_ISSUE_CODES.contains(issue.getIssueCode())) {
            throw new InvoiceValidationException(
                    "Issue '" + issue.getIssueCode() + "' cannot be dismissed. Correct the underlying invoice data instead."
            );
        }

        if (!issue.isResolved() || issue.getAcknowledgedAt() == null) {
            issue.setResolved(true);
            issue.setAcknowledgedBy(demoClerkIdentity);
            issue.setAcknowledgementReason(reason);
            issue.setAcknowledgedAt(LocalDateTime.now(clock));
            validationIssueRepository.save(issue);

            AuditLog auditLog = new AuditLog();
            auditLog.setInvoice(invoice);
            auditLog.setAction("WARNING_ACKNOWLEDGED");
            auditLog.setFieldName(issue.getFieldName() != null ? issue.getFieldName() : issue.getIssueCode());
            auditLog.setOldValue(issue.getIssueCode() + " (unresolved)");
            auditLog.setNewValue(issue.getIssueCode() + " (acknowledged: " + reason + ")");
            auditLog.setPerformedBy(demoClerkIdentity);
            auditLogRepository.save(auditLog);
        }

        return invoiceValidationService.validateInvoice(invoiceId);
    }

    /**
     * Returns chronological audit history (oldest to newest) for an invoice.
     */
    @Transactional(readOnly = true)
    public List<AuditLogResponseDto> getAuditLogs(Long invoiceId) {
        if (!invoiceRepository.existsById(invoiceId)) {
            throw new InvoiceNotFoundException(invoiceId);
        }
        return auditLogRepository.findByInvoiceIdOrderByCreatedAtAscIdAsc(invoiceId).stream()
                .map(AuditLogResponseDto::fromEntity)
                .toList();
    }

    private boolean applyLineItemUpdates(
            Invoice invoice,
            List<LineItemUpdateDto> incomingItems,
            List<AuditLog> changeLogs
    ) {
        List<InvoiceItem> existingItems = invoiceItemRepository.findByInvoiceId(invoice.getId());
        Map<Long, InvoiceItem> existingById = new HashMap<>();
        for (InvoiceItem item : existingItems) {
            if (item.getId() != null) {
                existingById.put(item.getId(), item);
            }
        }

        Set<Long> retainedIds = new HashSet<>();
        List<InvoiceItem> toSave = new ArrayList<>();
        boolean anyChanged = false;

        for (LineItemUpdateDto dto : incomingItems) {
            if (dto == null) {
                continue;
            }
            String desc = NormalizationUtil.trimToNull(dto.getDescription());
            if (dto.getId() == null) {
                InvoiceItem newItem = new InvoiceItem();
                newItem.setInvoice(invoice);
                newItem.setDescription(desc);
                newItem.setQuantity(dto.getQuantity());
                newItem.setUnitPrice(dto.getUnitPrice());
                newItem.setTotalPrice(dto.getTotalPrice());
                toSave.add(newItem);

                changeLogs.add(createAuditLog(
                        invoice,
                        "LINE_ITEM_ADDED",
                        "lineItems",
                        null,
                        formatLineItem(desc, dto.getQuantity(), dto.getUnitPrice(), dto.getTotalPrice())
                ));
                anyChanged = true;
            } else {
                InvoiceItem existing = existingById.get(dto.getId());
                if (existing == null) {
                    throw new IllegalArgumentException(
                            "Line item with id " + dto.getId() + " does not belong to invoice " + invoice.getId() + "."
                    );
                }
                retainedIds.add(existing.getId());

                boolean itemChanged = !Objects.equals(existing.getDescription(), desc)
                        || !bigDecimalEquals(existing.getQuantity(), dto.getQuantity())
                        || !bigDecimalEquals(existing.getUnitPrice(), dto.getUnitPrice())
                        || !bigDecimalEquals(existing.getTotalPrice(), dto.getTotalPrice());

                if (itemChanged) {
                    String oldSummary = formatLineItem(
                            existing.getDescription(),
                            existing.getQuantity(),
                            existing.getUnitPrice(),
                            existing.getTotalPrice()
                    );
                    String newSummary = formatLineItem(desc, dto.getQuantity(), dto.getUnitPrice(), dto.getTotalPrice());

                    existing.setDescription(desc);
                    existing.setQuantity(dto.getQuantity());
                    existing.setUnitPrice(dto.getUnitPrice());
                    existing.setTotalPrice(dto.getTotalPrice());
                    toSave.add(existing);

                    changeLogs.add(createAuditLog(
                            invoice,
                            "LINE_ITEM_UPDATED",
                            "lineItems[" + existing.getId() + "]",
                            oldSummary,
                            newSummary
                    ));
                    anyChanged = true;
                }
            }
        }

        List<InvoiceItem> toDelete = existingItems.stream()
                .filter(item -> item.getId() != null && !retainedIds.contains(item.getId()))
                .toList();

        if (!toDelete.isEmpty()) {
            for (InvoiceItem removed : toDelete) {
                changeLogs.add(createAuditLog(
                        invoice,
                        "LINE_ITEM_REMOVED",
                        "lineItems[" + removed.getId() + "]",
                        formatLineItem(removed.getDescription(), removed.getQuantity(), removed.getUnitPrice(), removed.getTotalPrice()),
                        null
                ));
            }
            invoiceItemRepository.deleteAll(toDelete);
            anyChanged = true;
        }

        if (!toSave.isEmpty()) {
            invoiceItemRepository.saveAll(toSave);
        }

        return anyChanged;
    }

    private void resolveExtractionFailureIssues(Long invoiceId) {
        List<ValidationIssue> issues = validationIssueRepository.findByInvoiceId(invoiceId);
        List<ValidationIssue> toUpdate = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(clock);

        for (ValidationIssue issue : issues) {
            if (!issue.isResolved() && "EXTRACTION_FAILED".equals(issue.getIssueCode())) {
                issue.setResolved(true);
                issue.setAcknowledgedBy(demoClerkIdentity);
                issue.setAcknowledgementReason("Replaced with manual invoice entry during human review");
                issue.setAcknowledgedAt(now);
                toUpdate.add(issue);
            }
        }

        if (!toUpdate.isEmpty()) {
            validationIssueRepository.saveAll(toUpdate);
        }
    }

    private void reconcileWarningsAfterEdit(Long invoiceId, Set<String> changedFields, boolean lineItemsChanged) {
        List<ValidationIssue> issues = validationIssueRepository.findByInvoiceId(invoiceId);
        List<ValidationIssue> toUpdate = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(clock);

        boolean duplicateKeyChanged = changedFields.contains("vendorName")
                || changedFields.contains("invoiceNumber")
                || changedFields.contains("totalAmount")
                || changedFields.contains("currency")
                || changedFields.contains("invoiceDate");

        boolean calculationFieldsChanged = lineItemsChanged
                || changedFields.contains("subtotal")
                || changedFields.contains("taxAmount")
                || changedFields.contains("discountAmount")
                || changedFields.contains("totalAmount")
                || changedFields.contains("currency");

        for (ValidationIssue issue : issues) {
            String field = issue.getFieldName();
            String code = issue.getIssueCode();

            boolean directFieldChanged = field != null && changedFields.contains(field);
            boolean lineItemFieldChanged = lineItemsChanged && field != null && field.startsWith("lineItems");

            // 1. Resolve unresolved AI extraction warnings for fields explicitly corrected by the clerk
            if (!issue.isResolved()
                    && AI_EXTRACTION_WARNING_CODES.contains(code)
                    && (directFieldChanged || lineItemFieldChanged)) {
                issue.setResolved(true);
                issue.setAcknowledgedBy(demoClerkIdentity);
                issue.setAcknowledgementReason("Corrected during human review");
                issue.setAcknowledgedAt(now);
                toUpdate.add(issue);
                continue;
            }

            // 2. Invalidate previous acknowledgements whenever relevant invoice fields change
            if (issue.isResolved() && issue.getAcknowledgedAt() != null) {
                boolean shouldInvalidate = directFieldChanged
                        || lineItemFieldChanged
                        || (duplicateKeyChanged && DUPLICATE_WARNING_CODES.contains(code))
                        || (calculationFieldsChanged && "UNVERIFIABLE_CALCULATION".equals(code))
                        || ((changedFields.contains("invoiceDate") || changedFields.contains("dueDate"))
                            && ("INVALID_DUE_DATE".equals(code) || "AMBIGUOUS_DATE".equals(code)));

                if (shouldInvalidate) {
                    issue.setResolved(false);
                    issue.setAcknowledgedBy(null);
                    issue.setAcknowledgementReason(null);
                    issue.setAcknowledgedAt(null);
                    toUpdate.add(issue);
                }
            }
        }

        if (!toUpdate.isEmpty()) {
            validationIssueRepository.saveAll(toUpdate);
        }
    }

    private void ensureEditable(Invoice invoice, String action) {
        InvoiceStatus status = invoice.getStatus();
        if (status != null && NON_EDITABLE_STATUSES.contains(status)) {
            throw new InvalidInvoiceStateException(
                    "Cannot " + action + " an invoice with status " + status.name() + "."
            );
        }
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

    private boolean trackStringChange(
            Invoice invoice,
            String fieldName,
            String oldValue,
            String newValue,
            List<AuditLog> changeLogs
    ) {
        if (Objects.equals(oldValue, newValue)) {
            return false;
        }
        changeLogs.add(createAuditLog(invoice, "FIELD_UPDATED", fieldName, oldValue, newValue));
        return true;
    }

    private boolean trackDateChange(
            Invoice invoice,
            String fieldName,
            LocalDate oldValue,
            LocalDate newValue,
            List<AuditLog> changeLogs
    ) {
        if (Objects.equals(oldValue, newValue)) {
            return false;
        }
        changeLogs.add(createAuditLog(
                invoice,
                "FIELD_UPDATED",
                fieldName,
                oldValue != null ? oldValue.toString() : null,
                newValue != null ? newValue.toString() : null
        ));
        return true;
    }

    private boolean trackAmountChange(
            Invoice invoice,
            String fieldName,
            BigDecimal oldValue,
            BigDecimal newValue,
            List<AuditLog> changeLogs
    ) {
        if (bigDecimalEquals(oldValue, newValue)) {
            return false;
        }
        changeLogs.add(createAuditLog(
                invoice,
                "FIELD_UPDATED",
                fieldName,
                oldValue != null ? oldValue.toPlainString() : null,
                newValue != null ? newValue.toPlainString() : null
        ));
        return true;
    }

    private boolean bigDecimalEquals(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private AuditLog createAuditLog(
            Invoice invoice,
            String action,
            String fieldName,
            String oldValue,
            String newValue
    ) {
        AuditLog log = new AuditLog();
        log.setInvoice(invoice);
        log.setAction(action);
        log.setFieldName(fieldName);
        log.setOldValue(oldValue);
        log.setNewValue(newValue);
        log.setPerformedBy(demoClerkIdentity);
        return log;
    }

    private String formatLineItem(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal totalPrice) {
        return "desc=" + (description == null ? "null" : description)
                + ", qty=" + (quantity == null ? "null" : quantity.toPlainString())
                + ", unitPrice=" + (unitPrice == null ? "null" : unitPrice.toPlainString())
                + ", total=" + (totalPrice == null ? "null" : totalPrice.toPlainString());
    }
}
