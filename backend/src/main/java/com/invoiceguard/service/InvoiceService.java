package com.invoiceguard.service;

import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.InvoiceStatisticsDto;
import com.invoiceguard.dto.LineItemResponseDto;
import com.invoiceguard.dto.ValidationIssueResponseDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.exception.InvoiceNotFoundException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.ValidationIssueRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Handles invoice upload, retrieval, duplicate file detection, upload audit logging,
 * and triggering automatic Gemini AI extraction for non-duplicate uploads.
 */
@Service
public class InvoiceService {

    private static final String PERFORMED_BY_SYSTEM = "SYSTEM";

    private final InvoiceRepository invoiceRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final ValidationIssueRepository validationIssueRepository;
    private final AuditLogRepository auditLogRepository;
    private final FileStorageService fileStorageService;
    private final InvoiceExtractionService invoiceExtractionService;
    private final InvoiceValidationService invoiceValidationService;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public InvoiceService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            ValidationIssueRepository validationIssueRepository,
            AuditLogRepository auditLogRepository,
            FileStorageService fileStorageService,
            InvoiceExtractionService invoiceExtractionService,
            InvoiceValidationService invoiceValidationService,
            PlatformTransactionManager transactionManager
    ) {
        this(
                invoiceRepository,
                invoiceItemRepository,
                validationIssueRepository,
                auditLogRepository,
                fileStorageService,
                invoiceExtractionService,
                invoiceValidationService,
                new TransactionTemplate(transactionManager)
        );
    }

    // Package-private constructor for unit testing
    InvoiceService(
            InvoiceRepository invoiceRepository,
            InvoiceItemRepository invoiceItemRepository,
            ValidationIssueRepository validationIssueRepository,
            AuditLogRepository auditLogRepository,
            FileStorageService fileStorageService,
            InvoiceExtractionService invoiceExtractionService,
            InvoiceValidationService invoiceValidationService,
            TransactionTemplate transactionTemplate
    ) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceItemRepository = invoiceItemRepository;
        this.validationIssueRepository = validationIssueRepository;
        this.auditLogRepository = auditLogRepository;
        this.fileStorageService = fileStorageService;
        this.invoiceExtractionService = invoiceExtractionService;
        this.invoiceValidationService = invoiceValidationService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Validates, hashes, stores, and persists an uploaded invoice file.
     * Existing invoices with the same hash are preserved; duplicate uploads are saved
     * with status DUPLICATE and skip Gemini extraction.
     * New uploads commit first, then invoke Gemini extraction outside the upload transaction.
     */
    public InvoiceResponseDto uploadInvoice(MultipartFile file) {
        // 1. Validate file extension, size, filename safety, and actual magic-byte content
        FileStorageService.ValidatedFile validatedFile = fileStorageService.validateFile(file);

        // 2. Generate SHA-256 hash of file contents
        String fileHash = fileStorageService.calculateSha256(file);

        // 3. Check whether an identical file has already been uploaded
        List<Invoice> existingWithSameHash = invoiceRepository.findByFileHash(fileHash);
        boolean duplicateDetected = !existingWithSameHash.isEmpty();
        Long duplicateOfInvoiceId = duplicateDetected ? findOriginalInvoiceId(existingWithSameHash, null) : null;

        // 4. Store the file using a UUID filename inside the configured uploads directory
        String storedFilePath = fileStorageService.storeFile(file, validatedFile.extension());

        Invoice savedInvoice;
        try {
            // 5. Commit upload record & audit log in a short transaction before calling Gemini
            savedInvoice = transactionTemplate.execute(status -> {
                Invoice invoice = new Invoice();
                invoice.setOriginalFileName(validatedFile.originalFileName());
                invoice.setFilePath(storedFilePath);
                invoice.setFileHash(fileHash);
                invoice.setStatus(duplicateDetected ? InvoiceStatus.DUPLICATE : InvoiceStatus.UPLOADED);

                Invoice persisted = invoiceRepository.save(invoice);

                AuditLog auditLog = new AuditLog();
                auditLog.setInvoice(persisted);
                auditLog.setAction(duplicateDetected ? "DUPLICATE_UPLOADED" : "UPLOADED");
                auditLog.setFieldName("status");
                auditLog.setOldValue(null);
                auditLog.setNewValue(persisted.getStatus().name());
                auditLog.setPerformedBy(PERFORMED_BY_SYSTEM);
                auditLogRepository.save(auditLog);

                return persisted;
            });
        } catch (RuntimeException ex) {
            // Clean up stored file if database persistence fails
            fileStorageService.deleteFileSilently(storedFilePath);
            throw ex;
        }

        // 6. Preserve DUPLICATE status and skip Gemini AI extraction for duplicate uploads
        if (duplicateDetected) {
            String message = "Warning: Identical file already exists (invoice ID " + duplicateOfInvoiceId
                    + "). This upload has been saved and marked as DUPLICATE for review. AI extraction was skipped.";
            return InvoiceResponseDto.fromEntity(savedInvoice, true, duplicateOfInvoiceId, message);
        }

        // 7. Start asynchronous background extraction (returns PROCESSING immediately)
        return invoiceExtractionService.startExtractionAsync(savedInvoice.getId(), false);
    }

    /**
     * Starts an asynchronous AI extraction retry for a failed or stalled invoice.
     */
    public InvoiceResponseDto retryExtraction(Long id) {
        return invoiceExtractionService.startExtractionAsync(id, true);
    }

    /**
     * Runs deterministic validation on an invoice and persists the results.
     */
    public ValidationResultDto validateInvoice(Long id) {
        return invoiceValidationService.validateInvoice(id);
    }

    /**
     * Retrieves the current validation results for an invoice without modifying the database.
     */
    public ValidationResultDto getValidationResult(Long id) {
        return invoiceValidationService.getValidationResult(id);
    }

    /**
     * Retrieves a single invoice by ID including extracted fields, line items,
     * duplicate information, validation issues, and validation summary.
     */
    @Transactional(readOnly = true)
    public InvoiceResponseDto getInvoiceById(Long id) {
        Invoice invoice = invoiceRepository.findById(id)
                .orElseThrow(() -> new InvoiceNotFoundException(id));

        InvoiceResponseDto dto = toResponseDto(invoice);
        dto.setLineItems(invoiceItemRepository.findByInvoiceId(id).stream()
                .map(LineItemResponseDto::fromEntity)
                .toList());
        dto.setValidationIssues(validationIssueRepository.findByInvoiceId(id).stream()
                .map(ValidationIssueResponseDto::fromEntity)
                .toList());
        dto.setValidationResult(invoiceValidationService.getValidationResult(id));
        return dto;
    }

    /**
     * Value object representing a validated stored invoice document for inline preview.
     */
    public record StoredFileContent(byte[] bytes, String mimeType, String safeFileName) {
    }

    /**
     * Reads the original stored invoice document for browser preview without exposing paths.
     */
    @Transactional(readOnly = true)
    public StoredFileContent getInvoiceFile(Long id) {
        Invoice invoice = invoiceRepository.findById(id)
                .orElseThrow(() -> new InvoiceNotFoundException(id));

        String mimeType = fileStorageService.resolveMimeType(invoice.getFilePath());
        byte[] bytes = fileStorageService.readFileBytes(invoice.getFilePath());
        String rawName = invoice.getOriginalFileName();
        String safeFileName = (rawName == null || rawName.isBlank())
                ? "invoice-" + id
                : rawName.replaceAll("[\\r\\n\"\\\\/]+", "_").trim();

        return new StoredFileContent(bytes, mimeType, safeFileName);
    }

    /**
     * Returns database-wide invoice counts across every lifecycle status.
     */
    @Transactional(readOnly = true)
    public InvoiceStatisticsDto getStatistics() {
        InvoiceStatisticsDto stats = new InvoiceStatisticsDto();
        stats.setTotalInvoices(invoiceRepository.count());
        stats.setUploaded(invoiceRepository.countByStatus(InvoiceStatus.UPLOADED));
        stats.setProcessing(invoiceRepository.countByStatus(InvoiceStatus.PROCESSING));
        stats.setNeedsReview(invoiceRepository.countByStatus(InvoiceStatus.NEEDS_REVIEW));
        stats.setReadyForApproval(invoiceRepository.countByStatus(InvoiceStatus.READY_FOR_APPROVAL));
        stats.setApproved(invoiceRepository.countByStatus(InvoiceStatus.APPROVED));
        stats.setDuplicates(invoiceRepository.countByStatus(InvoiceStatus.DUPLICATE));
        stats.setRejected(invoiceRepository.countByStatus(InvoiceStatus.REJECTED));
        stats.setExtractionFailed(invoiceRepository.countByStatus(InvoiceStatus.EXTRACTION_FAILED));
        return stats;
    }

    /**
     * Retrieves a paginated list of invoices.
     */
    @Transactional(readOnly = true)
    public Page<InvoiceResponseDto> getAllInvoices(Pageable pageable) {
        return invoiceRepository.findAll(pageable).map(this::toResponseDto);
    }

    /**
     * Retrieves a paginated list of invoices filtered by optional status and search keyword.
     */
    @Transactional(readOnly = true)
    public Page<InvoiceResponseDto> getInvoices(InvoiceStatus status, String search, Pageable pageable) {
        String keyword = search == null ? "" : search.trim();
        if (status == null && keyword.isEmpty()) {
            return invoiceRepository.findAll(pageable).map(this::toResponseDto);
        }
        return invoiceRepository.findByStatusAndKeyword(status, keyword, pageable).map(this::toResponseDto);
    }

    private InvoiceResponseDto toResponseDto(Invoice invoice) {
        boolean duplicateDetected = invoice.getStatus() == InvoiceStatus.DUPLICATE;
        Long duplicateOfInvoiceId = null;

        if (duplicateDetected && invoice.getFileHash() != null) {
            List<Invoice> matches = invoiceRepository.findByFileHash(invoice.getFileHash());
            duplicateOfInvoiceId = findOriginalInvoiceId(matches, invoice.getId());
        }

        String message = duplicateDetected
                ? "Duplicate invoice detected for review."
                : null;

        return InvoiceResponseDto.fromEntity(invoice, duplicateDetected, duplicateOfInvoiceId, message);
    }

    private Long findOriginalInvoiceId(List<Invoice> matches, Long currentInvoiceId) {
        return matches.stream()
                .map(Invoice::getId)
                .filter(Objects::nonNull)
                .filter(id -> !id.equals(currentInvoiceId))
                .min(Comparator.naturalOrder())
                .orElse(null);
    }
}
