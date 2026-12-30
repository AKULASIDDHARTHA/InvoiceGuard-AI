package com.invoiceguard.controller;

import com.invoiceguard.dto.AuditLogResponseDto;
import com.invoiceguard.dto.InvoiceApprovalRequestDto;
import com.invoiceguard.dto.InvoiceRejectionRequestDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.InvoiceStatisticsDto;
import com.invoiceguard.dto.InvoiceUpdateDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.dto.WarningAcknowledgementDto;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.service.InvoiceApprovalService;
import com.invoiceguard.service.InvoiceReviewService;
import com.invoiceguard.service.InvoiceService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * REST controller exposing invoice upload and retrieval endpoints.
 */
@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final InvoiceReviewService invoiceReviewService;
    private final InvoiceApprovalService invoiceApprovalService;

    public InvoiceController(
            InvoiceService invoiceService,
            InvoiceReviewService invoiceReviewService,
            InvoiceApprovalService invoiceApprovalService
    ) {
        this.invoiceService = invoiceService;
        this.invoiceReviewService = invoiceReviewService;
        this.invoiceApprovalService = invoiceApprovalService;
    }

    /**
     * Uploads an invoice file (PDF, JPG, JPEG, or PNG) via multipart/form-data.
     * Returns HTTP 202 Accepted when asynchronous background extraction starts,
     * or HTTP 201 Created when the upload is recorded as a DUPLICATE (extraction skipped).
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<InvoiceResponseDto> uploadInvoice(@RequestParam("file") MultipartFile file) {
        InvoiceResponseDto response = invoiceService.uploadInvoice(file);
        HttpStatus status = response.getStatus() == InvoiceStatus.PROCESSING
                ? HttpStatus.ACCEPTED
                : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    /**
     * Returns database-wide invoice counts for the dashboard.
     */
    @GetMapping("/statistics")
    public ResponseEntity<InvoiceStatisticsDto> getStatistics() {
        return ResponseEntity.ok(invoiceService.getStatistics());
    }

    /**
     * Retrieves a single invoice by its ID.
     */
    @GetMapping("/{id}")
    public ResponseEntity<InvoiceResponseDto> getInvoiceById(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getInvoiceById(id));
    }

    /**
     * Retrieves a paginated list of invoices (newest first by default),
     * with optional status filter and case-insensitive search by vendor or invoice number.
     */
    @GetMapping
    public ResponseEntity<Page<InvoiceResponseDto>> getAllInvoices(
            @RequestParam(required = false) InvoiceStatus status,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(invoiceService.getInvoices(status, search, pageable));
    }

    /**
     * Retries AI extraction asynchronously for an invoice with status EXTRACTION_FAILED
     * (or a genuinely stalled PROCESSING job) without re-uploading the document.
     */
    @PostMapping("/{id}/retry-extraction")
    public ResponseEntity<InvoiceResponseDto> retryExtraction(@PathVariable Long id) {
        InvoiceResponseDto response = invoiceService.retryExtraction(id);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /**
     * Runs deterministic financial and business-rule validation on an invoice.
     */
    @PostMapping("/{id}/validate")
    public ResponseEntity<ValidationResultDto> validateInvoice(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.validateInvoice(id));
    }

    /**
     * Retrieves the current validation summary and issues for an invoice.
     */
    @GetMapping("/{id}/validation")
    public ResponseEntity<ValidationResultDto> getValidationResult(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getValidationResult(id));
    }

    /**
     * Updates editable invoice fields and line items, records audit changes, and revalidates.
     */
    @PutMapping("/{id}")
    public ResponseEntity<InvoiceResponseDto> updateInvoice(
            @PathVariable Long id,
            @Valid @RequestBody InvoiceUpdateDto request
    ) {
        return ResponseEntity.ok(invoiceReviewService.updateInvoice(id, request));
    }

    /**
     * Explicitly acknowledges a reviewable WARNING/INFO validation issue with a reason.
     */
    @PostMapping("/{id}/issues/{issueId}/acknowledge")
    public ResponseEntity<ValidationResultDto> acknowledgeWarning(
            @PathVariable Long id,
            @PathVariable Long issueId,
            @Valid @RequestBody WarningAcknowledgementDto request
    ) {
        return ResponseEntity.ok(invoiceReviewService.acknowledgeWarning(id, issueId, request));
    }

    /**
     * Approves an invoice that is READY_FOR_APPROVAL after revalidation and duplicate checks.
     */
    @PostMapping("/{id}/approve")
    public ResponseEntity<InvoiceResponseDto> approveInvoice(
            @PathVariable Long id,
            @Valid @RequestBody InvoiceApprovalRequestDto request
    ) {
        return ResponseEntity.ok(invoiceApprovalService.approveInvoice(id, request));
    }

    /**
     * Rejects a non-approved invoice with a mandatory non-blank reason.
     */
    @PostMapping("/{id}/reject")
    public ResponseEntity<InvoiceResponseDto> rejectInvoice(
            @PathVariable Long id,
            @Valid @RequestBody InvoiceRejectionRequestDto request
    ) {
        return ResponseEntity.ok(invoiceApprovalService.rejectInvoice(id, request));
    }

    /**
     * Returns chronological audit history for an invoice.
     */
    @GetMapping("/{id}/audit-logs")
    public ResponseEntity<List<AuditLogResponseDto>> getAuditLogs(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceReviewService.getAuditLogs(id));
    }

    /**
     * Streams the stored original PDF or image inline for browser preview.
     */
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> getInvoiceFile(@PathVariable Long id) {
        InvoiceService.StoredFileContent content = invoiceService.getInvoiceFile(id);
        ContentDisposition disposition = ContentDisposition.inline()
                .filename(content.safeFileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(content.bytes());
    }
}
