package com.invoiceguard.service;

import com.invoiceguard.dto.InvoiceExtractionDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.LineItemExtractionDto;
import com.invoiceguard.dto.LineItemResponseDto;
import com.invoiceguard.dto.ValidationIssueResponseDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.enums.ValidationSeverity;
import com.invoiceguard.exception.ExtractionException;
import com.invoiceguard.exception.InvalidInvoiceStateException;
import com.invoiceguard.exception.InvoiceNotFoundException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.ValidationIssueRepository;
import com.invoiceguard.util.NormalizationUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

/**
 * Orchestrates asynchronous AI-based invoice extraction using a bounded background executor
 * and short, separate database transactions so no HTTP request thread or DB connection is
 * held open while waiting on the Gemini API.
 */
@Service
public class InvoiceExtractionService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceExtractionService.class);
    private static final String PERFORMED_BY_GEMINI = "SYSTEM_GEMINI";

    private static final String ISSUE_CODE_MISSING_FIELD = "MISSING_FIELD";
    private static final String ISSUE_CODE_UNCERTAIN_FIELD = "UNCERTAIN_FIELD";
    private static final String ISSUE_CODE_EXTRACTION_FAILED = "EXTRACTION_FAILED";

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final ValidationIssueRepository validationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final GeminiService geminiService;
    private final InvoiceValidationService invoiceValidationService;
    private final TransactionTemplate transactionTemplate;
    private final ExecutorService extractionExecutor;
    private final Clock clock;
    private final int stalledJobMinutes;

    // Tracks invoices with an active background extraction job in this JVM to prevent duplicates
    private final Set<Long> inProgressInvoiceIds = ConcurrentHashMap.newKeySet();

    @Autowired
    public InvoiceExtractionService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            ValidationIssueRepository validationIssueRepository,
            AuditLogRepository auditLogRepository,
            GeminiService geminiService,
            InvoiceValidationService invoiceValidationService,
            PlatformTransactionManager transactionManager,
            @Qualifier("invoiceExtractionExecutor") ExecutorService extractionExecutor,
            Clock clock,
            @Value("${gemini.stalled-job-minutes:12}") int stalledJobMinutes
    ) {
        this(
                invoiceRepository,
                invoiceItemRepository,
                validationIssueRepository,
                auditLogRepository,
                geminiService,
                invoiceValidationService,
                new TransactionTemplate(transactionManager),
                extractionExecutor,
                clock,
                stalledJobMinutes
        );
    }

    // Package-private constructor for unit testing
    InvoiceExtractionService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            ValidationIssueRepository validationIssueRepository,
            AuditLogRepository auditLogRepository,
            GeminiService geminiService,
            InvoiceValidationService invoiceValidationService,
            TransactionTemplate transactionTemplate,
            ExecutorService extractionExecutor,
            Clock clock,
            int stalledJobMinutes
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.validationIssueRepository = validationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.geminiService = geminiService;
        this.invoiceValidationService = invoiceValidationService;
        this.transactionTemplate = transactionTemplate;
        this.extractionExecutor = extractionExecutor;
        this.clock = clock;
        this.stalledJobMinutes = Math.max(1, stalledJobMinutes);
    }

    /**
     * Marks an invoice as PROCESSING, commits immediately, and submits Gemini extraction
     * to the bounded background executor. Prevents duplicate concurrent jobs for the same invoice.
     */
    public InvoiceResponseDto startExtractionAsync(Long invoiceId, boolean isRetry) {
        if (!inProgressInvoiceIds.add(invoiceId)) {
            throw new InvalidInvoiceStateException(
                    "Extraction is already running for invoice ID " + invoiceId + "."
            );
        }

        StartedJob startedJob;
        try {
            startedJob = markProcessing(invoiceId, isRetry);
        } catch (RuntimeException ex) {
            inProgressInvoiceIds.remove(invoiceId);
            throw ex;
        }

        // Snapshot PROCESSING DTO before starting the background thread so the 202 response
        // cannot race with a fast worker updating the entity instance.
        String responseMessage = isRetry
                ? "AI extraction retry started in the background. Status will update automatically."
                : "Invoice uploaded. AI extraction started in the background.";
        InvoiceResponseDto acceptedResponse =
                InvoiceResponseDto.fromEntity(startedJob.invoice(), false, null, responseMessage);

        try {
            extractionExecutor.execute(() -> runBackgroundExtraction(invoiceId, startedJob.filePath()));
        } catch (RejectedExecutionException ex) {
            inProgressInvoiceIds.remove(invoiceId);
            String message = "Extraction queue is currently full. Please retry extraction shortly.";
            log.warn("Background extraction rejected (invoiceId={}): queue saturated", invoiceId);
            saveExtractionFailure(invoiceId, message);
            throw new ExtractionException(message, HttpStatus.SERVICE_UNAVAILABLE, ex);
        }

        return acceptedResponse;
    }

    /**
     * Executes Gemini extraction completely outside any database transaction, then persists
     * results and runs validation (or records EXTRACTION_FAILED on error).
     */
    void runBackgroundExtraction(Long invoiceId, String filePath) {
        try {
            InvoiceExtractionDto extracted = geminiService.extractInvoiceData(filePath);
            InvoiceResponseDto saved = saveExtractionSuccess(invoiceId, extracted);
            applyValidation(invoiceId, saved);
        } catch (RuntimeException ex) {
            String safeMessage = toSafeErrorMessage(ex);
            log.warn("Background extraction failed (invoiceId={}, exception={}, message={})",
                    invoiceId, ex.getClass().getSimpleName(), safeMessage);
            saveExtractionFailure(invoiceId, safeMessage);
        } finally {
            inProgressInvoiceIds.remove(invoiceId);
        }
    }

    boolean isExtractionInProgress(Long invoiceId) {
        return inProgressInvoiceIds.contains(invoiceId);
    }

    /**
     * Convenience synchronous entry point retained for direct unit testing.
     */
    InvoiceResponseDto extractAfterUpload(Long invoiceId) {
        if (!inProgressInvoiceIds.add(invoiceId)) {
            throw new InvalidInvoiceStateException(
                    "Extraction is already running for invoice ID " + invoiceId + "."
            );
        }
        try {
            StartedJob job = markProcessing(invoiceId, false);
            try {
                InvoiceExtractionDto extracted = geminiService.extractInvoiceData(job.filePath());
                InvoiceResponseDto response = saveExtractionSuccess(invoiceId, extracted);
                return applyValidation(invoiceId, response);
            } catch (RuntimeException ex) {
                String safeMessage = toSafeErrorMessage(ex);
                log.warn("Extraction failed (invoiceId={}, exception={}, message={})",
                        invoiceId, ex.getClass().getSimpleName(), safeMessage);
                return saveExtractionFailure(invoiceId, safeMessage);
            }
        } finally {
            inProgressInvoiceIds.remove(invoiceId);
        }
    }

    private record StartedJob(Invoice invoice, String filePath) {
    }

    // Runs deterministic validation in its own transaction immediately after extraction commits
    private InvoiceResponseDto applyValidation(Long invoiceId, InvoiceResponseDto response) {
        ValidationResultDto validationResult = invoiceValidationService.validateInvoice(invoiceId);
        if (validationResult != null) {
            response.setStatus(validationResult.getStatus());
            response.setValidationIssues(validationResult.getValidationIssues());
            response.setValidationResult(validationResult);
            if (validationResult.getStatus() == InvoiceStatus.DUPLICATE) {
                response.setDuplicateDetected(true);
                response.setMessage("Warning: Duplicate invoice detected during validation.");
            } else if (validationResult.isReadyForApproval()) {
                response.setMessage("Invoice uploaded, extracted, and validated. Ready for human approval.");
            } else {
                response.setMessage("Invoice uploaded, extracted, and validated with "
                        + validationResult.getErrorCount() + " error(s) and "
                        + validationResult.getWarningCount() + " warning(s) to review.");
            }
        }
        return response;
    }

    // Transaction 1: validate state (allowing recovery of genuinely stalled PROCESSING jobs),
    // transition to PROCESSING, and record audit entry
    private StartedJob markProcessing(Long invoiceId, boolean isRetry) {
        return transactionTemplate.execute(status -> {
            Invoice invoice = invoiceRepository.findById(invoiceId)
                    .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

            if (invoice.getStatus() == InvoiceStatus.APPROVED) {
                throw new InvalidInvoiceStateException("Cannot retry extraction for an approved invoice.");
            }
            if (invoice.getStatus() == InvoiceStatus.DUPLICATE) {
                throw new InvalidInvoiceStateException("Cannot extract or retry extraction for a duplicate invoice.");
            }
            if (invoice.getStatus() == InvoiceStatus.REJECTED) {
                throw new InvalidInvoiceStateException("Cannot extract or retry extraction for a rejected invoice.");
            }

            if (isRetry) {
                boolean isFailed = invoice.getStatus() == InvoiceStatus.EXTRACTION_FAILED;
                boolean isStalledProcessing = invoice.getStatus() == InvoiceStatus.PROCESSING
                        && isStalled(invoice);
                if (!isFailed && !isStalledProcessing) {
                    throw new InvalidInvoiceStateException(
                            invoice.getStatus() == InvoiceStatus.PROCESSING
                                    ? "Extraction is already in progress for this invoice."
                                    : "Retry extraction is only allowed for invoices with status EXTRACTION_FAILED or stalled PROCESSING jobs."
                    );
                }
            }

            String previousStatus = invoice.getStatus() != null ? invoice.getStatus().name() : null;
            invoice.setStatus(InvoiceStatus.PROCESSING);
            Invoice saved = invoiceRepository.saveAndFlush(invoice);

            saveAuditLog(
                    saved,
                    isRetry ? "EXTRACTION_RETRY_STARTED" : "EXTRACTION_STARTED",
                    "status",
                    previousStatus,
                    InvoiceStatus.PROCESSING.name()
            );

            return new StartedJob(saved, saved.getFilePath());
        });
    }

    private boolean isStalled(Invoice invoice) {
        LocalDateTime referenceTime = invoice.getUpdatedAt() != null ? invoice.getUpdatedAt() : invoice.getCreatedAt();
        if (referenceTime == null) {
            return true;
        }
        LocalDateTime threshold = LocalDateTime.now(clock).minusMinutes(stalledJobMinutes);
        return referenceTime.isBefore(threshold);
    }

    // Transaction 2a: persist extracted data, line items, validation issues, and NEEDS_REVIEW status
    private InvoiceResponseDto saveExtractionSuccess(Long invoiceId, InvoiceExtractionDto extracted) {
        return transactionTemplate.execute(status -> {
            Invoice invoice = invoiceRepository.findById(invoiceId)
                    .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

            invoice.setVendorName(NormalizationUtil.trimToNull(extracted.getVendorName()));
            invoice.setNormalizedVendorName(NormalizationUtil.normalizeVendorName(extracted.getVendorName()));
            invoice.setInvoiceNumber(NormalizationUtil.trimToNull(extracted.getInvoiceNumber())); // preserves leading zeros
            invoice.setNormalizedInvoiceNumber(NormalizationUtil.normalizeInvoiceNumber(extracted.getInvoiceNumber()));
            invoice.setInvoiceDate(extracted.getInvoiceDate());
            invoice.setDueDate(extracted.getDueDate());
            invoice.setCurrency(NormalizationUtil.normalizeCurrency(extracted.getCurrency()));
            invoice.setSubtotal(extracted.getSubtotal());
            invoice.setTaxAmount(extracted.getTaxAmount());
            invoice.setDiscountAmount(extracted.getDiscountAmount());
            invoice.setTotalAmount(extracted.getTotalAmount());

            // Never automatically approve an invoice
            invoice.setStatus(InvoiceStatus.NEEDS_REVIEW);
            Invoice savedInvoice = invoiceRepository.save(invoice);

            // Replace existing line items cleanly to prevent duplicates on retry
            invoiceItemRepository.deleteByInvoiceId(invoiceId);
            List<InvoiceItem> itemsToSave = extracted.getLineItems().stream()
                    .filter(item -> item != null)
                    .map(item -> toInvoiceItemEntity(savedInvoice, item))
                    .toList();
            List<InvoiceItem> savedItems = itemsToSave.isEmpty()
                    ? List.of()
                    : invoiceItemRepository.saveAll(itemsToSave);

            // Mark obsolete EXTRACTION_FAILED issues as resolved (preserving history),
            // and replace superseded MISSING_FIELD / UNCERTAIN_FIELD rows.
            resolveObsoleteExtractionFailureIssues(
                    invoiceId,
                    "Superseded by successful AI extraction."
            );
            clearPreviousFieldExtractionIssues(invoiceId);

            List<ValidationIssue> issuesToSave = buildExtractionIssues(savedInvoice, extracted);
            List<ValidationIssue> savedIssues = issuesToSave.isEmpty()
                    ? List.of()
                    : validationIssueRepository.saveAll(issuesToSave);

            saveAuditLog(
                    savedInvoice,
                    "EXTRACTION_COMPLETED",
                    "status",
                    InvoiceStatus.PROCESSING.name(),
                    InvoiceStatus.NEEDS_REVIEW.name()
            );

            String message = savedIssues.isEmpty()
                    ? "Invoice uploaded and extracted successfully. Ready for human review."
                    : "Invoice uploaded and extracted with " + savedIssues.size()
                        + " validation issue(s) to review.";

            InvoiceResponseDto response = InvoiceResponseDto.fromEntity(savedInvoice, false, null, message);
            response.setLineItems(savedItems.stream().map(LineItemResponseDto::fromEntity).toList());
            response.setValidationIssues(savedIssues.stream().map(ValidationIssueResponseDto::fromEntity).toList());
            return response;
        });
    }

    // Transaction 2b: preserve file and invoice record, mark EXTRACTION_FAILED, log error
    private InvoiceResponseDto saveExtractionFailure(Long invoiceId, String safeMessage) {
        return transactionTemplate.execute(status -> {
            Invoice invoice = invoiceRepository.findById(invoiceId)
                    .orElseThrow(() -> new InvoiceNotFoundException(invoiceId));

            String previousStatus = invoice.getStatus() != null ? invoice.getStatus().name() : null;
            invoice.setStatus(InvoiceStatus.EXTRACTION_FAILED);
            Invoice savedInvoice = invoiceRepository.save(invoice);

            // Preserve historical EXTRACTION_FAILED records by marking earlier ones resolved
            resolveObsoleteExtractionFailureIssues(
                    invoiceId,
                    "Superseded by a newer extraction attempt failure."
            );
            clearPreviousFieldExtractionIssues(invoiceId);

            ValidationIssue issue = new ValidationIssue();
            issue.setInvoice(savedInvoice);
            issue.setFieldName(null);
            issue.setIssueCode(ISSUE_CODE_EXTRACTION_FAILED);
            issue.setMessage(safeMessage);
            issue.setSeverity(ValidationSeverity.ERROR);
            issue.setResolved(false);
            ValidationIssue savedIssue = validationIssueRepository.save(issue);

            saveAuditLog(
                    savedInvoice,
                    "EXTRACTION_FAILED",
                    "status",
                    previousStatus,
                    InvoiceStatus.EXTRACTION_FAILED.name()
            );

            InvoiceResponseDto response = InvoiceResponseDto.fromEntity(
                    savedInvoice,
                    false,
                    null,
                    "Invoice file was saved, but AI extraction failed: " + safeMessage
                            + " You can retry using POST /api/invoices/" + invoiceId + "/retry-extraction."
            );
            response.setValidationIssues(List.of(ValidationIssueResponseDto.fromEntity(savedIssue)));
            return response;
        });
    }

    private void resolveObsoleteExtractionFailureIssues(Long invoiceId, String reason) {
        List<ValidationIssue> existing = validationIssueRepository.findByInvoiceId(invoiceId);
        List<ValidationIssue> toResolve = existing.stream()
                .filter(issue -> ISSUE_CODE_EXTRACTION_FAILED.equals(issue.getIssueCode()) && !issue.isResolved())
                .toList();
        if (!toResolve.isEmpty()) {
            LocalDateTime now = LocalDateTime.now(clock);
            for (ValidationIssue issue : toResolve) {
                issue.setResolved(true);
                issue.setAcknowledgedBy(PERFORMED_BY_GEMINI);
                issue.setAcknowledgementReason(reason);
                issue.setAcknowledgedAt(now);
            }
            validationIssueRepository.saveAll(toResolve);
        }
    }

    private void clearPreviousFieldExtractionIssues(Long invoiceId) {
        List<ValidationIssue> existing = validationIssueRepository.findByInvoiceId(invoiceId);
        List<ValidationIssue> toDelete = existing.stream()
                .filter(issue -> ISSUE_CODE_MISSING_FIELD.equals(issue.getIssueCode())
                        || ISSUE_CODE_UNCERTAIN_FIELD.equals(issue.getIssueCode()))
                .toList();
        if (!toDelete.isEmpty()) {
            validationIssueRepository.deleteAll(toDelete);
        }
    }

    private List<ValidationIssue> buildExtractionIssues(Invoice invoice, InvoiceExtractionDto extracted) {
        Set<String> missing = normalizeFieldNames(extracted.getMissingFields());
        Set<String> uncertain = normalizeFieldNames(extracted.getUncertainFields());

        // Also ensure null core fields are flagged even if the model omits them from missingFields
        if (invoice.getVendorName() == null) missing.add("vendorName");
        if (invoice.getInvoiceNumber() == null) missing.add("invoiceNumber");
        if (invoice.getInvoiceDate() == null && !uncertain.contains("invoiceDate")) missing.add("invoiceDate");
        if (invoice.getTotalAmount() == null) missing.add("totalAmount");

        List<ValidationIssue> issues = new java.util.ArrayList<>();
        for (String field : missing) {
            if (uncertain.contains(field)) {
                continue; // report ambiguous fields once under UNCERTAIN_FIELD
            }
            ValidationIssue issue = new ValidationIssue();
            issue.setInvoice(invoice);
            issue.setFieldName(field);
            issue.setIssueCode(ISSUE_CODE_MISSING_FIELD);
            issue.setMessage("Field '" + field + "' was not found in the invoice document.");
            issue.setSeverity(ValidationSeverity.WARNING);
            issue.setResolved(false);
            issues.add(issue);
        }

        for (String field : uncertain) {
            ValidationIssue issue = new ValidationIssue();
            issue.setInvoice(invoice);
            issue.setFieldName(field);
            issue.setIssueCode(ISSUE_CODE_UNCERTAIN_FIELD);
            issue.setMessage("Field '" + field + "' was unreadable or ambiguous and requires human review.");
            issue.setSeverity(ValidationSeverity.WARNING);
            issue.setResolved(false);
            issues.add(issue);
        }

        return issues;
    }

    private InvoiceItem toInvoiceItemEntity(Invoice invoice, LineItemExtractionDto dto) {
        InvoiceItem item = new InvoiceItem();
        item.setInvoice(invoice);
        item.setDescription(NormalizationUtil.trimToNull(dto.getDescription()));
        item.setQuantity(dto.getQuantity());
        item.setUnitPrice(dto.getUnitPrice());
        item.setTotalPrice(dto.getTotalPrice());
        return item;
    }

    private void saveAuditLog(Invoice invoice, String action, String fieldName, String oldValue, String newValue) {
        AuditLog auditLog = new AuditLog();
        auditLog.setInvoice(invoice);
        auditLog.setAction(action);
        auditLog.setFieldName(fieldName);
        auditLog.setOldValue(oldValue);
        auditLog.setNewValue(newValue);
        auditLog.setPerformedBy(PERFORMED_BY_GEMINI);
        auditLogRepository.save(auditLog);
    }

    private Set<String> normalizeFieldNames(List<String> rawFields) {
        Set<String> result = new LinkedHashSet<>();
        if (rawFields == null) {
            return result;
        }
        for (String field : rawFields) {
            if (field != null && !field.isBlank()) {
                result.add(field.trim());
            }
        }
        return result;
    }

    private String toSafeErrorMessage(RuntimeException ex) {
        if (ex instanceof ExtractionException) {
            return ex.getMessage();
        }
        return "An error occurred while extracting or saving invoice data.";
    }
}
