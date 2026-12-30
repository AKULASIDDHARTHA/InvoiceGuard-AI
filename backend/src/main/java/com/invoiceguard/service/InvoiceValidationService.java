package com.invoiceguard.service;

import com.invoiceguard.dto.ValidationIssueResponseDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.enums.ValidationSeverity;
import com.invoiceguard.exception.InvoiceNotFoundException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.ValidationIssueRepository;
import com.invoiceguard.util.NormalizationUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Deterministic financial and business-rule validation engine for InvoiceGuard AI.
 *
 * Independently verifies AI-extracted invoice values using BigDecimal arithmetic
 * without modifying extracted amounts or automatically approving any invoice.
 */
@Service
public class InvoiceValidationService {

    private static final String PERFORMED_BY_VALIDATOR = "SYSTEM_VALIDATOR";
    private static final int DEFAULT_DECIMAL_SCALE = 2;

    // Issue codes owned by this validator (used for idempotent updates and auto-resolution).
    // Issues outside this set (such as AI UNCERTAIN_FIELD / MISSING_FIELD) are preserved untouched.
    private static final Set<String> DETERMINISTIC_ISSUE_CODES = Set.of(
            "MISSING_VENDOR",
            "MISSING_INVOICE_NUMBER",
            "MISSING_INVOICE_DATE",
            "MISSING_TOTAL",
            "MISSING_CURRENCY",
            "MISSING_LINE_ITEMS",
            "MISSING_LINE_ITEM_DESCRIPTION",
            "MISSING_QUANTITY",
            "INVALID_QUANTITY",
            "MISSING_UNIT_PRICE",
            "MISSING_LINE_TOTAL",
            "NEGATIVE_AMOUNT",
            "LINE_ITEM_MISMATCH",
            "SUBTOTAL_MISMATCH",
            "TOTAL_MISMATCH",
            "INVALID_DUE_DATE",
            "FUTURE_INVOICE_DATE",
            "MISSING_DUE_DATE",
            "AMBIGUOUS_DATE",
            "AMBIGUOUS_CURRENCY",
            "UNSUPPORTED_CURRENCY",
            "POSSIBLE_DUPLICATE",
            "DUPLICATE_REVIEW_WARNING",
            "CONFIRMED_DUPLICATE",
            "UNVERIFIABLE_CALCULATION"
    );

    // Statuses that ordinary validation must never overwrite
    private static final Set<InvoiceStatus> PROTECTED_STATUSES = Set.of(
            InvoiceStatus.APPROVED,
            InvoiceStatus.REJECTED,
            InvoiceStatus.EXTRACTION_FAILED,
            InvoiceStatus.PROCESSING
    );

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final ValidationIssueRepository validationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final Clock clock;
    private final BigDecimal roundingTolerance;

    public InvoiceValidationService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            ValidationIssueRepository validationIssueRepository,
            AuditLogRepository auditLogRepository,
            Clock clock,
            @Value("${app.validation.rounding-tolerance:0.01}") BigDecimal roundingTolerance
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.validationIssueRepository = validationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.clock = clock;
        this.roundingTolerance = roundingTolerance != null ? roundingTolerance.abs() : new BigDecimal("0.01");
    }

    /**
     * Lightweight value object holding a validation finding produced during a run.
     */
    record ValidationCandidate(
            String fieldName,
            String issueCode,
            String message,
            ValidationSeverity severity
    ) {
        String key() {
            return issueCode + "|" + (fieldName == null ? "" : fieldName);
        }
    }

    /**
     * Holds the resolved currency decimal precision and effective rounding tolerance.
     */
    record CurrencyContext(String currencyCode, int scale, BigDecimal tolerance) {
    }

    /**
     * Runs all deterministic checks on an invoice, reconciles validation issues
     * idempotently (preserving AI extraction warnings), updates status safely,
     * and records an audit log entry.
     */
    @Transactional
    public ValidationResultDto validateInvoice(Long invoiceId) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

        List<InvoiceItem> items = invoiceItemRepository.findByInvoiceId(invoiceId);
        List<ValidationIssue> existingIssues = validationIssueRepository.findByInvoiceId(invoiceId);
        List<ValidationCandidate> candidates = new ArrayList<>();

        CurrencyContext currencyContext = validateCurrency(invoice, candidates);
        validateRequiredFields(invoice, items, candidates);
        validateDates(invoice, existingIssues, candidates);
        validateLineItems(items, currencyContext, candidates);
        BigDecimal calculatedSubtotal = validateSubtotal(invoice, items, currencyContext, candidates);
        BigDecimal calculatedGrandTotal = validateGrandTotal(invoice, calculatedSubtotal, currencyContext, candidates);
        boolean confirmedDuplicate = validateDuplicates(invoice, candidates);

        List<ValidationIssue> allIssues = reconcileIssues(invoice, existingIssues, candidates);

        InvoiceStatus previousStatus = invoice.getStatus();
        InvoiceStatus newStatus = determineNextStatus(previousStatus, confirmedDuplicate, allIssues);
        if (newStatus != previousStatus) {
            invoice.setStatus(newStatus);
            invoiceRepository.save(invoice);
        }

        ValidationResultDto result = buildResultDto(
                invoice.getId(),
                invoice.getStatus(),
                allIssues,
                calculatedSubtotal,
                calculatedGrandTotal
        );

        saveValidationAuditLog(invoice, previousStatus, invoice.getStatus(), result);
        return result;
    }

    /**
     * Returns the current persisted validation results and recalculated summary amounts
     * without modifying the database.
     */
    @Transactional(readOnly = true)
    public ValidationResultDto getValidationResult(Long invoiceId) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

        List<InvoiceItem> items = invoiceItemRepository.findByInvoiceId(invoiceId);
        List<ValidationIssue> existingIssues = validationIssueRepository.findByInvoiceId(invoiceId);

        CurrencyContext currencyContext = resolveCurrencyContext(invoice.getCurrency());
        BigDecimal calculatedSubtotal = computeLineItemsSubtotal(items, currencyContext.scale());
        BigDecimal calculatedGrandTotal = computeExpectedGrandTotal(invoice, currencyContext.scale());

        return buildResultDto(
                invoice.getId(),
                invoice.getStatus(),
                existingIssues,
                calculatedSubtotal,
                calculatedGrandTotal
        );
    }

    /**
     * Validates presence of core required and review-required invoice fields.
     * Note: invoiceDate absence is handled inside validateDates() to avoid duplicate issues.
     */
    void validateRequiredFields(Invoice invoice, List<InvoiceItem> items, List<ValidationCandidate> out) {
        if (isBlank(invoice.getVendorName())) {
            out.add(new ValidationCandidate(
                    "vendorName",
                    "MISSING_VENDOR",
                    "Vendor name is missing or unreadable.",
                    ValidationSeverity.ERROR
            ));
        }

        if (isBlank(invoice.getInvoiceNumber())) {
            out.add(new ValidationCandidate(
                    "invoiceNumber",
                    "MISSING_INVOICE_NUMBER",
                    "Invoice number is missing or unreadable.",
                    ValidationSeverity.ERROR
            ));
        }

        if (invoice.getTotalAmount() == null) {
            out.add(new ValidationCandidate(
                    "totalAmount",
                    "MISSING_TOTAL",
                    "Grand total amount is missing or unreadable.",
                    ValidationSeverity.ERROR
            ));
        }

        if (items == null || items.isEmpty()) {
            out.add(new ValidationCandidate(
                    "lineItems",
                    "MISSING_LINE_ITEMS",
                    "No line items were extracted. Human review is required.",
                    ValidationSeverity.WARNING
            ));
        }
    }

    /**
     * Validates each line item's completeness, signs, and quantity * unitPrice = totalPrice arithmetic.
     */
    void validateLineItems(
            List<InvoiceItem> items,
            CurrencyContext currencyContext,
            List<ValidationCandidate> out
    ) {
        if (items == null || items.isEmpty()) {
            return;
        }

        for (int i = 0; i < items.size(); i++) {
            InvoiceItem item = items.get(i);
            int position = i + 1;
            String fieldPrefix = "lineItems[" + position + "]";

            if (isBlank(item.getDescription())) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".description",
                        "MISSING_LINE_ITEM_DESCRIPTION",
                        "Line item #" + position + " is missing a description.",
                        ValidationSeverity.WARNING
                ));
            }

            BigDecimal quantity = item.getQuantity();
            BigDecimal unitPrice = item.getUnitPrice();
            BigDecimal totalPrice = item.getTotalPrice();

            if (quantity == null) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".quantity",
                        "MISSING_QUANTITY",
                        "Line item #" + position + " is missing a quantity.",
                        ValidationSeverity.WARNING
                ));
            } else if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".quantity",
                        "INVALID_QUANTITY",
                        "Line item #" + position + " has a zero or negative quantity (" + quantity.toPlainString() + ").",
                        ValidationSeverity.ERROR
                ));
            }

            if (unitPrice == null) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".unitPrice",
                        "MISSING_UNIT_PRICE",
                        "Line item #" + position + " is missing a unit price.",
                        ValidationSeverity.WARNING
                ));
            } else if (unitPrice.compareTo(BigDecimal.ZERO) < 0) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".unitPrice",
                        "NEGATIVE_AMOUNT",
                        "Line item #" + position + " has a negative unit price (" + unitPrice.toPlainString() + "). Review if this is a discount or credit line.",
                        ValidationSeverity.WARNING
                ));
            }

            if (totalPrice == null) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".totalPrice",
                        "MISSING_LINE_TOTAL",
                        "Line item #" + position + " is missing a total price.",
                        ValidationSeverity.WARNING
                ));
            } else if (totalPrice.compareTo(BigDecimal.ZERO) < 0) {
                out.add(new ValidationCandidate(
                        fieldPrefix + ".totalPrice",
                        "NEGATIVE_AMOUNT",
                        "Line item #" + position + " has a negative total price (" + totalPrice.toPlainString() + "). Review if this is a discount or credit line.",
                        ValidationSeverity.WARNING
                ));
            }

            if (quantity != null && unitPrice != null && totalPrice != null
                    && quantity.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal expectedLineTotal = quantity.multiply(unitPrice)
                        .setScale(currencyContext.scale(), RoundingMode.HALF_UP);
                BigDecimal difference = expectedLineTotal.subtract(totalPrice).abs();
                if (difference.compareTo(currencyContext.tolerance()) > 0) {
                    out.add(new ValidationCandidate(
                            fieldPrefix + ".totalPrice",
                            "LINE_ITEM_MISMATCH",
                            "Line item #" + position + " calculation mismatch: expected "
                                    + expectedLineTotal.toPlainString()
                                    + " (" + quantity.toPlainString() + " x " + unitPrice.toPlainString() + ")"
                                    + " but extracted total is " + totalPrice.toPlainString()
                                    + " (difference: " + difference.toPlainString() + ").",
                            ValidationSeverity.ERROR
                    ));
                }
            }
        }
    }

    /**
     * Sums all line item totals and compares the result with the extracted subtotal.
     */
    BigDecimal validateSubtotal(
            Invoice invoice,
            List<InvoiceItem> items,
            CurrencyContext currencyContext,
            List<ValidationCandidate> out
    ) {
        if (items == null || items.isEmpty()) {
            return null;
        }

        BigDecimal calculatedSubtotal = computeLineItemsSubtotal(items, currencyContext.scale());
        if (calculatedSubtotal == null) {
            out.add(new ValidationCandidate(
                    "subtotal",
                    "UNVERIFIABLE_CALCULATION",
                    "Subtotal could not be verified because one or more line item totals are missing.",
                    ValidationSeverity.WARNING
            ));
            return null;
        }

        BigDecimal extractedSubtotal = invoice.getSubtotal();
        if (extractedSubtotal == null) {
            out.add(new ValidationCandidate(
                    "subtotal",
                    "UNVERIFIABLE_CALCULATION",
                    "Extracted subtotal is missing, so line item sum (" + calculatedSubtotal.toPlainString() + ") could not be compared.",
                    ValidationSeverity.WARNING
            ));
            return calculatedSubtotal;
        }

        BigDecimal difference = calculatedSubtotal.subtract(extractedSubtotal).abs();
        if (difference.compareTo(currencyContext.tolerance()) > 0) {
            out.add(new ValidationCandidate(
                    "subtotal",
                    "SUBTOTAL_MISMATCH",
                    "Subtotal mismatch: sum of line items is " + calculatedSubtotal.toPlainString()
                            + " but extracted subtotal is " + extractedSubtotal.toPlainString()
                            + " (difference: " + difference.toPlainString() + ").",
                    ValidationSeverity.ERROR
            ));
        }

        return calculatedSubtotal;
    }

    /**
     * Validates standard tax-exclusive formula: expectedTotal = subtotal + taxAmount - discountAmount.
     * Avoids assuming unknown tax/discount are zero and flags credit notes or tax-inclusive pricing for review.
     */
    BigDecimal validateGrandTotal(
            Invoice invoice,
            BigDecimal calculatedSubtotal,
            CurrencyContext currencyContext,
            List<ValidationCandidate> out
    ) {
        BigDecimal subtotal = invoice.getSubtotal();
        BigDecimal taxAmount = invoice.getTaxAmount();
        BigDecimal discountAmount = invoice.getDiscountAmount();
        BigDecimal totalAmount = invoice.getTotalAmount();

        if ((totalAmount != null && totalAmount.compareTo(BigDecimal.ZERO) < 0)
                || (subtotal != null && subtotal.compareTo(BigDecimal.ZERO) < 0)) {
            out.add(new ValidationCandidate(
                    "totalAmount",
                    "UNVERIFIABLE_CALCULATION",
                    "Negative subtotal or total amount detected (possible credit note or refund). Human review required.",
                    ValidationSeverity.WARNING
            ));
            return null;
        }

        if (totalAmount == null) {
            return null;
        }

        if (subtotal == null) {
            out.add(new ValidationCandidate(
                    "totalAmount",
                    "UNVERIFIABLE_CALCULATION",
                    "Grand total could not be verified because extracted subtotal is missing.",
                    ValidationSeverity.WARNING
            ));
            return null;
        }

        // Do not assume unknown tax or discount values are zero
        if (taxAmount == null || discountAmount == null) {
            List<String> missingComponents = new ArrayList<>();
            if (taxAmount == null) missingComponents.add("taxAmount");
            if (discountAmount == null) missingComponents.add("discountAmount");
            out.add(new ValidationCandidate(
                    "totalAmount",
                    "UNVERIFIABLE_CALCULATION",
                    "Grand total could not be verified automatically because "
                            + String.join(" and ", missingComponents)
                            + " is missing (unknown values are not assumed to be zero).",
                    ValidationSeverity.WARNING
            ));
            return null;
        }

        BigDecimal expectedTotal = subtotal.add(taxAmount).subtract(discountAmount)
                .setScale(currencyContext.scale(), RoundingMode.HALF_UP);
        BigDecimal difference = expectedTotal.subtract(totalAmount).abs();

        if (difference.compareTo(currencyContext.tolerance()) > 0) {
            // Flag likely tax-inclusive pricing for human review rather than marking it invalid
            BigDecimal subtotalMinusDiscount = subtotal.subtract(discountAmount)
                    .setScale(currencyContext.scale(), RoundingMode.HALF_UP);
            if (taxAmount.compareTo(BigDecimal.ZERO) > 0
                    && (subtotal.subtract(totalAmount).abs().compareTo(currencyContext.tolerance()) <= 0
                        || subtotalMinusDiscount.subtract(totalAmount).abs().compareTo(currencyContext.tolerance()) <= 0)) {
                out.add(new ValidationCandidate(
                        "totalAmount",
                        "UNVERIFIABLE_CALCULATION",
                        "Invoice may use tax-inclusive pricing (extracted total " + totalAmount.toPlainString()
                                + " matches subtotal before adding tax " + taxAmount.toPlainString()
                                + "). Human review required.",
                        ValidationSeverity.WARNING
                ));
            } else {
                String extraNote = totalAmount.compareTo(expectedTotal) > 0
                        ? " This may indicate uncaptured additional charges (such as shipping or fees)."
                        : "";
                out.add(new ValidationCandidate(
                        "totalAmount",
                        "TOTAL_MISMATCH",
                        "Grand total mismatch: expected " + expectedTotal.toPlainString()
                                + " (subtotal + tax - discount) but extracted total is " + totalAmount.toPlainString()
                                + " (difference: " + difference.toPlainString() + ")." + extraNote,
                        ValidationSeverity.ERROR
                ));
            }
        }

        return expectedTotal;
    }

    /**
     * Validates invoiceDate and dueDate against each other and the injectable Clock.
     */
    void validateDates(
            Invoice invoice,
            List<ValidationIssue> existingIssues,
            List<ValidationCandidate> out
    ) {
        LocalDate today = LocalDate.now(clock);
        LocalDate invoiceDate = invoice.getInvoiceDate();
        LocalDate dueDate = invoice.getDueDate();

        boolean invoiceDateFlaggedUncertain = hasUnresolvedAiUncertainty(existingIssues, "invoiceDate");
        boolean dueDateFlaggedUncertain = hasUnresolvedAiUncertainty(existingIssues, "dueDate");

        if (invoiceDate == null) {
            if (invoiceDateFlaggedUncertain) {
                out.add(new ValidationCandidate(
                        "invoiceDate",
                        "AMBIGUOUS_DATE",
                        "Invoice date is ambiguous or unreadable and requires human review.",
                        ValidationSeverity.WARNING
                ));
            } else {
                out.add(new ValidationCandidate(
                        "invoiceDate",
                        "MISSING_INVOICE_DATE",
                        "Invoice date is missing or unreadable.",
                        ValidationSeverity.ERROR
                ));
            }
        } else if (invoiceDate.isAfter(today)) {
            out.add(new ValidationCandidate(
                    "invoiceDate",
                    "FUTURE_INVOICE_DATE",
                    "Invoice date (" + invoiceDate + ") is in the future compared to " + today + ".",
                    ValidationSeverity.WARNING
            ));
        }

        if (dueDate == null) {
            if (dueDateFlaggedUncertain) {
                out.add(new ValidationCandidate(
                        "dueDate",
                        "AMBIGUOUS_DATE",
                        "Due date is ambiguous or unreadable and requires human review.",
                        ValidationSeverity.WARNING
                ));
            } else {
                out.add(new ValidationCandidate(
                        "dueDate",
                        "MISSING_DUE_DATE",
                        "Payment due date is missing.",
                        ValidationSeverity.WARNING
                ));
            }
        } else if (invoiceDate != null && dueDate.isBefore(invoiceDate)) {
            out.add(new ValidationCandidate(
                    "dueDate",
                    "INVALID_DUE_DATE",
                    "Due date (" + dueDate + ") is earlier than invoice date (" + invoiceDate + ").",
                    ValidationSeverity.WARNING
            ));
        }
    }

    /**
     * Validates that the currency is present and is a recognized ISO 4217 code.
     * Ambiguous symbols like "$" or "€" are flagged rather than guessed.
     */
    CurrencyContext validateCurrency(Invoice invoice, List<ValidationCandidate> out) {
        String rawCurrency = invoice.getCurrency();
        if (isBlank(rawCurrency)) {
            out.add(new ValidationCandidate(
                    "currency",
                    "MISSING_CURRENCY",
                    "Currency is missing. Human review is required.",
                    ValidationSeverity.WARNING
            ));
            return new CurrencyContext(null, DEFAULT_DECIMAL_SCALE, roundingTolerance);
        }

        String normalized = NormalizationUtil.normalizeCurrency(rawCurrency);
        if (!normalized.matches("[A-Z]{3}")) {
            out.add(new ValidationCandidate(
                    "currency",
                    "AMBIGUOUS_CURRENCY",
                    "Currency '" + rawCurrency.trim() + "' is ambiguous or not an ISO 4217 code. Symbols are not guessed automatically.",
                    ValidationSeverity.WARNING
            ));
            return new CurrencyContext(null, DEFAULT_DECIMAL_SCALE, roundingTolerance);
        }

        try {
            Currency currency = Currency.getInstance(normalized);
            int scale = Math.max(currency.getDefaultFractionDigits(), 0);
            return new CurrencyContext(currency.getCurrencyCode(), scale, roundingTolerance);
        } catch (IllegalArgumentException ex) {
            out.add(new ValidationCandidate(
                    "currency",
                    "UNSUPPORTED_CURRENCY",
                    "Currency code '" + normalized + "' is not a recognized ISO 4217 currency.",
                    ValidationSeverity.WARNING
            ));
            return new CurrencyContext(null, DEFAULT_DECIMAL_SCALE, roundingTolerance);
        }
    }

    /**
     * Runs business-level duplicate checks (preserving existing SHA-256 upload detection):
     * A) Same normalized vendor + invoice number as an APPROVED invoice -> CONFIRMED_DUPLICATE (ERROR).
     * B) Same normalized vendor + invoice number as another pending invoice -> DUPLICATE_REVIEW_WARNING (WARNING).
     * C) Same normalized vendor + total + currency + invoiceDate with different invoice number -> POSSIBLE_DUPLICATE (WARNING).
     */
    boolean validateDuplicates(Invoice invoice, List<ValidationCandidate> out) {
        Long currentId = invoice.getId();
        String normVendor = resolveNormalizedVendor(invoice);
        String normInvoiceNumber = resolveNormalizedInvoiceNumber(invoice);
        boolean confirmedDuplicate = false;

        List<Invoice> exactKeyMatches = List.of();
        if (normVendor != null && normInvoiceNumber != null) {
            exactKeyMatches = invoiceRepository
                    .findByNormalizedVendorNameAndNormalizedInvoiceNumber(normVendor, normInvoiceNumber)
                    .stream()
                    .filter(other -> other.getId() != null && !other.getId().equals(currentId))
                    .toList();

            List<Long> approvedIds = exactKeyMatches.stream()
                    .filter(other -> other.getStatus() == InvoiceStatus.APPROVED)
                    .map(Invoice::getId)
                    .toList();

            if (!approvedIds.isEmpty()) {
                confirmedDuplicate = true;
                out.add(new ValidationCandidate(
                        "invoiceNumber",
                        "CONFIRMED_DUPLICATE",
                        "Confirmed duplicate: vendor and invoice number already match approved invoice ID(s): "
                                + formatIds(approvedIds) + ".",
                        ValidationSeverity.ERROR
                ));
            } else {
                List<Long> pendingIds = exactKeyMatches.stream()
                        .filter(other -> other.getStatus() != InvoiceStatus.REJECTED)
                        .map(Invoice::getId)
                        .toList();
                if (!pendingIds.isEmpty()) {
                    out.add(new ValidationCandidate(
                            "invoiceNumber",
                            "DUPLICATE_REVIEW_WARNING",
                            "Another pending invoice already uses the same vendor and invoice number (invoice ID(s): "
                                    + formatIds(pendingIds) + "). Human review required.",
                            ValidationSeverity.WARNING
                    ));
                }
            }
        }

        // Check C: same vendor, total amount, currency, and invoice date, different invoice number
        String currency = NormalizationUtil.normalizeCurrency(invoice.getCurrency());
        if (normVendor != null
                && invoice.getTotalAmount() != null
                && currency != null
                && invoice.getInvoiceDate() != null) {
            List<Long> exactKeyIds = exactKeyMatches.stream()
                    .map(Invoice::getId)
                    .filter(Objects::nonNull)
                    .toList();

            List<Long> possibleIds = invoiceRepository
                    .findPotentialDuplicates(normVendor, invoice.getTotalAmount(), currency, invoice.getInvoiceDate(), currentId)
                    .stream()
                    .filter(other -> other.getId() != null && !other.getId().equals(currentId))
                    .filter(other -> other.getStatus() != InvoiceStatus.REJECTED)
                    .filter(other -> !exactKeyIds.contains(other.getId()))
                    .map(Invoice::getId)
                    .toList();

            if (!possibleIds.isEmpty()) {
                out.add(new ValidationCandidate(
                        "totalAmount",
                        "POSSIBLE_DUPLICATE",
                        "Possible duplicate invoice with matching vendor, total amount, currency, and invoice date "
                                + "but different invoice number (invoice ID(s): " + formatIds(possibleIds) + ").",
                        ValidationSeverity.WARNING
                ));
            }
        }

        return confirmedDuplicate;
    }

    private List<ValidationIssue> reconcileIssues(
            Invoice invoice,
            List<ValidationIssue> existingIssues,
            List<ValidationCandidate> candidates
    ) {
        Map<String, ValidationIssue> existingDeterministicByKey = new HashMap<>();
        List<ValidationIssue> preservedIssues = new ArrayList<>();

        for (ValidationIssue issue : existingIssues) {
            if (DETERMINISTIC_ISSUE_CODES.contains(issue.getIssueCode())) {
                String key = issue.getIssueCode() + "|" + (issue.getFieldName() == null ? "" : issue.getFieldName());
                existingDeterministicByKey.put(key, issue);
            } else {
                // Preserve AI extraction warnings and any non-deterministic issues untouched
                preservedIssues.add(issue);
            }
        }

        List<ValidationIssue> issuesToSave = new ArrayList<>();
        Map<String, ValidationCandidate> activeCandidateKeys = new HashMap<>();

        for (ValidationCandidate candidate : candidates) {
            activeCandidateKeys.put(candidate.key(), candidate);
            ValidationIssue existing = existingDeterministicByKey.get(candidate.key());
            if (existing != null) {
                existing.setMessage(candidate.message());
                existing.setSeverity(candidate.severity());
                // Preserve explicit clerk acknowledgements on WARNING/INFO issues unless invalidated by an edit.
                // ERROR issues can never be acknowledged and always remain unresolved while active.
                boolean keepAcknowledged = candidate.severity() != ValidationSeverity.ERROR
                        && existing.isResolved()
                        && existing.getAcknowledgedAt() != null;
                if (!keepAcknowledged) {
                    existing.setResolved(false);
                }
                issuesToSave.add(existing);
            } else {
                ValidationIssue created = new ValidationIssue();
                created.setInvoice(invoice);
                created.setFieldName(candidate.fieldName());
                created.setIssueCode(candidate.issueCode());
                created.setMessage(candidate.message());
                created.setSeverity(candidate.severity());
                created.setResolved(false);
                issuesToSave.add(created);
            }
        }

        // Resolve outdated deterministic issues when underlying data has been corrected
        for (Map.Entry<String, ValidationIssue> entry : existingDeterministicByKey.entrySet()) {
            if (!activeCandidateKeys.containsKey(entry.getKey())) {
                ValidationIssue outdated = entry.getValue();
                if (!outdated.isResolved()) {
                    outdated.setResolved(true);
                }
                issuesToSave.add(outdated);
            }
        }

        List<ValidationIssue> savedDeterministic = issuesToSave.isEmpty()
                ? List.of()
                : validationIssueRepository.saveAll(issuesToSave);

        List<ValidationIssue> combined = new ArrayList<>(preservedIssues);
        combined.addAll(savedDeterministic);
        return combined;
    }

    private InvoiceStatus determineNextStatus(
            InvoiceStatus currentStatus,
            boolean confirmedDuplicate,
            List<ValidationIssue> allIssues
    ) {
        if (currentStatus != null && PROTECTED_STATUSES.contains(currentStatus)) {
            return currentStatus;
        }
        if (confirmedDuplicate) {
            return InvoiceStatus.DUPLICATE;
        }

        boolean hasUnresolvedErrorsOrWarnings = allIssues.stream()
                .filter(issue -> !issue.isResolved())
                .anyMatch(issue -> issue.getSeverity() == ValidationSeverity.ERROR
                        || issue.getSeverity() == ValidationSeverity.WARNING);

        // Never automatically set APPROVED
        return hasUnresolvedErrorsOrWarnings
                ? InvoiceStatus.NEEDS_REVIEW
                : InvoiceStatus.READY_FOR_APPROVAL;
    }

    private ValidationResultDto buildResultDto(
            Long invoiceId,
            InvoiceStatus status,
            List<ValidationIssue> issues,
            BigDecimal calculatedSubtotal,
            BigDecimal calculatedGrandTotal
    ) {
        long errorCount = issues.stream()
                .filter(i -> !i.isResolved() && i.getSeverity() == ValidationSeverity.ERROR)
                .count();
        long warningCount = issues.stream()
                .filter(i -> !i.isResolved() && i.getSeverity() == ValidationSeverity.WARNING)
                .count();
        long infoCount = issues.stream()
                .filter(i -> !i.isResolved() && i.getSeverity() == ValidationSeverity.INFO)
                .count();

        ValidationResultDto dto = new ValidationResultDto();
        dto.setInvoiceId(invoiceId);
        dto.setStatus(status);
        dto.setErrorCount(errorCount);
        dto.setWarningCount(warningCount);
        dto.setInfoCount(infoCount);
        dto.setReadyForApproval(status == InvoiceStatus.READY_FOR_APPROVAL && errorCount == 0 && warningCount == 0);
        dto.setCalculatedSubtotal(calculatedSubtotal);
        dto.setCalculatedGrandTotal(calculatedGrandTotal);
        dto.setValidationIssues(issues.stream().map(ValidationIssueResponseDto::fromEntity).toList());
        return dto;
    }

    private CurrencyContext resolveCurrencyContext(String rawCurrency) {
        String normalized = NormalizationUtil.normalizeCurrency(rawCurrency);
        if (normalized == null || !normalized.matches("[A-Z]{3}")) {
            return new CurrencyContext(null, DEFAULT_DECIMAL_SCALE, roundingTolerance);
        }
        try {
            Currency currency = Currency.getInstance(normalized);
            int scale = Math.max(currency.getDefaultFractionDigits(), 0);
            return new CurrencyContext(currency.getCurrencyCode(), scale, roundingTolerance);
        } catch (IllegalArgumentException ex) {
            return new CurrencyContext(null, DEFAULT_DECIMAL_SCALE, roundingTolerance);
        }
    }

    private BigDecimal computeLineItemsSubtotal(List<InvoiceItem> items, int scale) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (InvoiceItem item : items) {
            if (item.getTotalPrice() == null) {
                return null;
            }
            sum = sum.add(item.getTotalPrice());
        }
        return sum.setScale(scale, RoundingMode.HALF_UP);
    }

    private BigDecimal computeExpectedGrandTotal(Invoice invoice, int scale) {
        if (invoice.getSubtotal() == null || invoice.getTaxAmount() == null || invoice.getDiscountAmount() == null) {
            return null;
        }
        return invoice.getSubtotal()
                .add(invoice.getTaxAmount())
                .subtract(invoice.getDiscountAmount())
                .setScale(scale, RoundingMode.HALF_UP);
    }

    private boolean hasUnresolvedAiUncertainty(List<ValidationIssue> issues, String fieldName) {
        if (issues == null) {
            return false;
        }
        return issues.stream()
                .filter(issue -> !issue.isResolved())
                .filter(issue -> "UNCERTAIN_FIELD".equals(issue.getIssueCode()))
                .anyMatch(issue -> fieldName.equals(issue.getFieldName()));
    }

    private void saveValidationAuditLog(
            Invoice invoice,
            InvoiceStatus previousStatus,
            InvoiceStatus newStatus,
            ValidationResultDto result
    ) {
        AuditLog auditLog = new AuditLog();
        auditLog.setInvoice(invoice);
        auditLog.setAction("VALIDATED");
        auditLog.setFieldName("status");
        auditLog.setOldValue(previousStatus != null ? previousStatus.name() : null);
        auditLog.setNewValue(newStatus != null ? newStatus.name() : null);
        auditLog.setPerformedBy(PERFORMED_BY_VALIDATOR);
        auditLogRepository.save(auditLog);
    }

    private String resolveNormalizedVendor(Invoice invoice) {
        String fromRaw = NormalizationUtil.normalizeVendorName(invoice.getVendorName());
        return fromRaw != null ? fromRaw : NormalizationUtil.normalizeVendorName(invoice.getNormalizedVendorName());
    }

    private String resolveNormalizedInvoiceNumber(Invoice invoice) {
        String fromRaw = NormalizationUtil.normalizeInvoiceNumber(invoice.getInvoiceNumber());
        return fromRaw != null ? fromRaw : NormalizationUtil.normalizeInvoiceNumber(invoice.getNormalizedInvoiceNumber());
    }

    private String formatIds(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
