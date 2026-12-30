package com.invoiceguard.service;

import com.invoiceguard.dto.AuditLogResponseDto;
import com.invoiceguard.dto.InvoiceApprovalRequestDto;
import com.invoiceguard.dto.InvoiceRejectionRequestDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.InvoiceUpdateDto;
import com.invoiceguard.dto.LineItemUpdateDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.dto.WarningAcknowledgementDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.enums.ValidationSeverity;
import com.invoiceguard.exception.InvalidInvoiceStateException;
import com.invoiceguard.exception.InvoiceValidationException;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.ValidationIssueRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceReviewAndApprovalServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-30T12:00:00Z"),
            ZoneOffset.UTC
    );

    @Mock
    private InvoiceRepository invoiceRepository;

    @Mock
    private InvoiceItemRepository invoiceItemRepository;

    @Mock
    private ValidationIssueRepository validationIssueRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    @Mock
    private InvoiceValidationService invoiceValidationService;

    private InvoiceReviewService reviewService;
    private InvoiceApprovalService approvalService;

    @BeforeEach
    void setUp() {
        reviewService = new InvoiceReviewService(
                invoiceRepository,
                invoiceItemRepository,
                validationIssueRepository,
                auditLogRepository,
                invoiceValidationService,
                FIXED_CLOCK,
                "demo-clerk"
        );
        approvalService = new InvoiceApprovalService(
                invoiceRepository,
                invoiceItemRepository,
                auditLogRepository,
                invoiceValidationService,
                FIXED_CLOCK,
                "demo-clerk"
        );

        lenient().when(invoiceRepository.saveAndFlush(any(Invoice.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(auditLogRepository.saveAndFlush(any(AuditLog.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(auditLogRepository.saveAll(anyList()))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(invoiceItemRepository.findByInvoiceId(any()))
                .thenReturn(List.of());
        lenient().when(validationIssueRepository.findByInvoiceId(any()))
                .thenReturn(List.of());
    }

    @Test
    void updateInvoiceRecalculatesNormalizedFieldsLogsChangesAndRevalidates() {
        Invoice invoice = createInvoice(1L, InvoiceStatus.NEEDS_REVIEW, 1L);
        when(invoiceRepository.findById(1L)).thenReturn(Optional.of(invoice));

        ValidationResultDto revalidated = createValidationResult(1L, InvoiceStatus.READY_FOR_APPROVAL, 0, 0);
        when(invoiceValidationService.validateInvoice(1L)).thenReturn(revalidated);

        InvoiceUpdateDto request = new InvoiceUpdateDto();
        request.setVersion(1L);
        request.setVendorName("  Acme  Global LLC ");
        request.setInvoiceNumber(" inv-0099 ");
        request.setInvoiceDate(invoice.getInvoiceDate());
        request.setDueDate(invoice.getDueDate());
        request.setCurrency("usd");
        request.setSubtotal(invoice.getSubtotal());
        request.setTaxAmount(invoice.getTaxAmount());
        request.setDiscountAmount(invoice.getDiscountAmount());
        request.setTotalAmount(invoice.getTotalAmount());

        InvoiceResponseDto response = reviewService.updateInvoice(1L, request);

        assertEquals("Acme  Global LLC", invoice.getVendorName());
        assertEquals("acme global llc", invoice.getNormalizedVendorName());
        assertEquals("inv-0099", invoice.getInvoiceNumber());
        assertEquals("INV-0099", invoice.getNormalizedInvoiceNumber());
        assertEquals(InvoiceStatus.READY_FOR_APPROVAL, response.getValidationResult().getStatus());
        verify(invoiceValidationService).validateInvoice(1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AuditLog>> logCaptor = ArgumentCaptor.forClass(List.class);
        verify(auditLogRepository).saveAll(logCaptor.capture());
        assertTrue(logCaptor.getValue().stream().anyMatch(l -> "vendorName".equals(l.getFieldName()) && "demo-clerk".equals(l.getPerformedBy())));
        assertTrue(logCaptor.getValue().stream().anyMatch(l -> "invoiceNumber".equals(l.getFieldName())));
    }

    @Test
    void updateLineItemsAddsUpdatesAndRemovesCorrectly() {
        Invoice invoice = createInvoice(2L, InvoiceStatus.NEEDS_REVIEW, 1L);
        InvoiceItem existingKeep = new InvoiceItem();
        existingKeep.setId(10L);
        existingKeep.setInvoice(invoice);
        existingKeep.setDescription("Old Item");
        existingKeep.setQuantity(new BigDecimal("1"));
        existingKeep.setUnitPrice(new BigDecimal("50.00"));
        existingKeep.setTotalPrice(new BigDecimal("50.00"));

        InvoiceItem existingRemove = new InvoiceItem();
        existingRemove.setId(11L);
        existingRemove.setInvoice(invoice);
        existingRemove.setDescription("Obsolete Item");
        existingRemove.setQuantity(new BigDecimal("1"));
        existingRemove.setUnitPrice(new BigDecimal("25.00"));
        existingRemove.setTotalPrice(new BigDecimal("25.00"));

        when(invoiceRepository.findById(2L)).thenReturn(Optional.of(invoice));
        when(invoiceItemRepository.findByInvoiceId(2L)).thenReturn(List.of(existingKeep, existingRemove));
        when(invoiceValidationService.validateInvoice(2L))
                .thenReturn(createValidationResult(2L, InvoiceStatus.NEEDS_REVIEW, 0, 1));

        LineItemUpdateDto updatedItem = new LineItemUpdateDto();
        updatedItem.setId(10L);
        updatedItem.setDescription("Updated Item");
        updatedItem.setQuantity(new BigDecimal("2"));
        updatedItem.setUnitPrice(new BigDecimal("50.00"));
        updatedItem.setTotalPrice(new BigDecimal("100.00"));

        LineItemUpdateDto addedItem = new LineItemUpdateDto();
        addedItem.setDescription("New Item");
        addedItem.setQuantity(new BigDecimal("1"));
        addedItem.setUnitPrice(new BigDecimal("100.00"));
        addedItem.setTotalPrice(new BigDecimal("100.00"));

        InvoiceUpdateDto request = buildUpdateFromInvoice(invoice);
        request.setLineItems(List.of(updatedItem, addedItem));

        reviewService.updateInvoice(2L, request);

        verify(invoiceItemRepository).deleteAll(List.of(existingRemove));
        verify(invoiceItemRepository).saveAll(anyList());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AuditLog>> logCaptor = ArgumentCaptor.forClass(List.class);
        verify(auditLogRepository).saveAll(logCaptor.capture());
        assertTrue(logCaptor.getValue().stream().anyMatch(l -> "LINE_ITEM_ADDED".equals(l.getAction())));
        assertTrue(logCaptor.getValue().stream().anyMatch(l -> "LINE_ITEM_UPDATED".equals(l.getAction())));
        assertTrue(logCaptor.getValue().stream().anyMatch(l -> "LINE_ITEM_REMOVED".equals(l.getAction())));
    }

    @Test
    void updateInvoiceResolvesAiWarningAndInvalidatesStaleAcknowledgement() {
        Invoice invoice = createInvoice(3L, InvoiceStatus.NEEDS_REVIEW, 1L);
        ValidationIssue aiWarning = new ValidationIssue();
        aiWarning.setId(50L);
        aiWarning.setInvoice(invoice);
        aiWarning.setFieldName("vendorName");
        aiWarning.setIssueCode("UNCERTAIN_FIELD");
        aiWarning.setSeverity(ValidationSeverity.WARNING);
        aiWarning.setResolved(false);

        ValidationIssue ackedDueDate = new ValidationIssue();
        ackedDueDate.setId(51L);
        ackedDueDate.setInvoice(invoice);
        ackedDueDate.setFieldName("dueDate");
        ackedDueDate.setIssueCode("INVALID_DUE_DATE");
        ackedDueDate.setSeverity(ValidationSeverity.WARNING);
        ackedDueDate.setResolved(true);
        ackedDueDate.setAcknowledgedBy("demo-clerk");
        ackedDueDate.setAcknowledgementReason("Confirmed");
        ackedDueDate.setAcknowledgedAt(LocalDateTime.now(FIXED_CLOCK));

        when(invoiceRepository.findById(3L)).thenReturn(Optional.of(invoice));
        when(validationIssueRepository.findByInvoiceId(3L)).thenReturn(List.of(aiWarning, ackedDueDate));
        when(invoiceValidationService.validateInvoice(3L))
                .thenReturn(createValidationResult(3L, InvoiceStatus.NEEDS_REVIEW, 0, 1));

        InvoiceUpdateDto request = buildUpdateFromInvoice(invoice);
        request.setVendorName("Corrected Vendor");
        request.setDueDate(LocalDate.of(2027, 2, 1));

        reviewService.updateInvoice(3L, request);

        assertTrue(aiWarning.isResolved());
        assertNotNull(aiWarning.getAcknowledgedAt());
        assertFalse(ackedDueDate.isResolved());
        assertNull(ackedDueDate.getAcknowledgedAt());
    }

    @Test
    void acknowledgeWarningRefusesMathErrorsAndAllowsReviewableWarning() {
        Invoice invoice = createInvoice(4L, InvoiceStatus.NEEDS_REVIEW, 1L);
        ValidationIssue mathError = new ValidationIssue();
        mathError.setId(60L);
        mathError.setInvoice(invoice);
        mathError.setFieldName("totalAmount");
        mathError.setIssueCode("TOTAL_MISMATCH");
        mathError.setSeverity(ValidationSeverity.ERROR);
        mathError.setResolved(false);

        ValidationIssue warning = new ValidationIssue();
        warning.setId(61L);
        warning.setInvoice(invoice);
        warning.setFieldName("dueDate");
        warning.setIssueCode("MISSING_DUE_DATE");
        warning.setSeverity(ValidationSeverity.WARNING);
        warning.setResolved(false);

        when(invoiceRepository.findById(4L)).thenReturn(Optional.of(invoice));
        when(validationIssueRepository.findById(60L)).thenReturn(Optional.of(mathError));
        when(validationIssueRepository.findById(61L)).thenReturn(Optional.of(warning));
        when(invoiceValidationService.validateInvoice(4L))
                .thenReturn(createValidationResult(4L, InvoiceStatus.READY_FOR_APPROVAL, 0, 0));

        WarningAcknowledgementDto ackRequest = new WarningAcknowledgementDto();
        ackRequest.setVersion(1L);
        ackRequest.setReason("Verified with vendor email");

        assertThrows(InvoiceValidationException.class,
                () -> reviewService.acknowledgeWarning(4L, 60L, ackRequest));

        ValidationResultDto result = reviewService.acknowledgeWarning(4L, 61L, ackRequest);

        assertTrue(warning.isResolved());
        assertEquals("demo-clerk", warning.getAcknowledgedBy());
        assertEquals("Verified with vendor email", warning.getAcknowledgementReason());
        assertEquals(InvoiceStatus.READY_FOR_APPROVAL, result.getStatus());
    }

    @Test
    void cannotEditApprovedOrRejectedInvoices() {
        Invoice approved = createInvoice(5L, InvoiceStatus.APPROVED, 2L);
        Invoice rejected = createInvoice(6L, InvoiceStatus.REJECTED, 2L);
        when(invoiceRepository.findById(5L)).thenReturn(Optional.of(approved));
        when(invoiceRepository.findById(6L)).thenReturn(Optional.of(rejected));

        InvoiceUpdateDto update = buildUpdateFromInvoice(approved);
        assertThrows(InvalidInvoiceStateException.class, () -> reviewService.updateInvoice(5L, update));
        assertThrows(InvalidInvoiceStateException.class, () -> reviewService.updateInvoice(6L, update));
        verify(invoiceRepository, never()).saveAndFlush(any());
    }

    @Test
    void approveInvoiceSucceedsSetsApprovedAtAndLogsAudit() {
        Invoice invoice = createInvoice(7L, InvoiceStatus.READY_FOR_APPROVAL, 2L);
        when(invoiceRepository.findById(7L)).thenReturn(Optional.of(invoice));
        when(invoiceValidationService.validateInvoice(7L))
                .thenReturn(createValidationResult(7L, InvoiceStatus.READY_FOR_APPROVAL, 0, 0));
        when(invoiceRepository.existsApprovedDuplicate("acme supplies", "INV-0042", 7L))
                .thenReturn(false);

        InvoiceResponseDto response = approvalService.approveInvoice(7L, new InvoiceApprovalRequestDto(2L));

        assertEquals(InvoiceStatus.APPROVED, response.getStatus());
        assertNotNull(response.getApprovedAt());
        verify(invoiceRepository).saveAndFlush(invoice);

        ArgumentCaptor<AuditLog> logCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).saveAndFlush(logCaptor.capture());
        assertEquals("APPROVED", logCaptor.getValue().getAction());
        assertEquals("demo-clerk", logCaptor.getValue().getPerformedBy());
    }

    @Test
    void approveInvoiceFailsWithUnresolvedErrors() {
        Invoice invoice = createInvoice(8L, InvoiceStatus.READY_FOR_APPROVAL, 2L);
        when(invoiceRepository.findById(8L)).thenReturn(Optional.of(invoice));
        when(invoiceValidationService.validateInvoice(8L))
                .thenReturn(createValidationResult(8L, InvoiceStatus.NEEDS_REVIEW, 1, 0));

        assertThrows(InvoiceValidationException.class,
                () -> approvalService.approveInvoice(8L, new InvoiceApprovalRequestDto(2L)));
        verify(invoiceRepository, never()).saveAndFlush(any());
    }

    @Test
    void approveInvoiceRejectsDuplicateAndHandlesDatabaseUniqueConstraint() {
        Invoice invoice = createInvoice(9L, InvoiceStatus.READY_FOR_APPROVAL, 2L);
        when(invoiceRepository.findById(9L)).thenReturn(Optional.of(invoice));
        when(invoiceValidationService.validateInvoice(9L))
                .thenReturn(createValidationResult(9L, InvoiceStatus.READY_FOR_APPROVAL, 0, 0));
        when(invoiceRepository.existsApprovedDuplicate("acme supplies", "INV-0042", 9L))
                .thenReturn(true);

        assertThrows(InvalidInvoiceStateException.class,
                () -> approvalService.approveInvoice(9L, new InvoiceApprovalRequestDto(2L)));

        // Simulate race condition where DB partial unique index catches concurrent duplicate approval
        when(invoiceRepository.existsApprovedDuplicate("acme supplies", "INV-0042", 9L))
                .thenReturn(false);
        when(invoiceRepository.saveAndFlush(any(Invoice.class)))
                .thenThrow(new DataIntegrityViolationException("uq_invoices_approved_vendor_number"));

        assertThrows(InvalidInvoiceStateException.class,
                () -> approvalService.approveInvoice(9L, new InvoiceApprovalRequestDto(2L)));
        verify(auditLogRepository, never()).saveAndFlush(any());
    }

    @Test
    void approveAndUpdateRejectStaleVersion() {
        Invoice invoice = createInvoice(10L, InvoiceStatus.READY_FOR_APPROVAL, 5L);
        when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));

        assertThrows(InvalidInvoiceStateException.class,
                () -> approvalService.approveInvoice(10L, new InvoiceApprovalRequestDto(4L)));

        InvoiceUpdateDto update = buildUpdateFromInvoice(invoice);
        update.setVersion(4L);
        assertThrows(InvalidInvoiceStateException.class,
                () -> reviewService.updateInvoice(10L, update));
    }

    @Test
    void rejectInvoiceRequiresReasonAndBlocksAlreadyApproved() {
        Invoice invoice = createInvoice(11L, InvoiceStatus.NEEDS_REVIEW, 1L);
        Invoice approved = createInvoice(12L, InvoiceStatus.APPROVED, 1L);
        when(invoiceRepository.findById(11L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.findById(12L)).thenReturn(Optional.of(approved));

        InvoiceRejectionRequestDto blankReason = new InvoiceRejectionRequestDto();
        blankReason.setVersion(1L);
        blankReason.setReason("   ");
        assertThrows(IllegalArgumentException.class, () -> approvalService.rejectInvoice(11L, blankReason));

        InvoiceRejectionRequestDto validReason = new InvoiceRejectionRequestDto();
        validReason.setVersion(1L);
        validReason.setReason("Incorrect supplier information");
        assertThrows(InvalidInvoiceStateException.class, () -> approvalService.rejectInvoice(12L, validReason));

        InvoiceResponseDto response = approvalService.rejectInvoice(11L, validReason);
        assertEquals(InvoiceStatus.REJECTED, response.getStatus());

        ArgumentCaptor<AuditLog> logCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).saveAndFlush(logCaptor.capture());
        assertEquals("REJECTED", logCaptor.getValue().getAction());
        assertTrue(logCaptor.getValue().getNewValue().contains("Incorrect supplier information"));
    }

    @Test
    void getAuditLogsReturnsChronologicalEntries() {
        AuditLog log1 = new AuditLog();
        log1.setId(1L);
        log1.setAction("UPLOADED");
        AuditLog log2 = new AuditLog();
        log2.setId(2L);
        log2.setAction("APPROVED");

        when(invoiceRepository.existsById(1L)).thenReturn(true);
        when(auditLogRepository.findByInvoiceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(log1, log2));

        List<AuditLogResponseDto> logs = reviewService.getAuditLogs(1L);

        assertEquals(2, logs.size());
        assertEquals("UPLOADED", logs.get(0).getAction());
        assertEquals("APPROVED", logs.get(1).getAction());
    }

    @Test
    void manualEntryOnExtractionFailedTransitionsOutResolvesIssueAndLogsAudit() {
        Invoice failed = createInvoice(20L, InvoiceStatus.EXTRACTION_FAILED, 1L);
        failed.setVendorName(null);
        failed.setNormalizedVendorName(null);

        ValidationIssue failedIssue = new ValidationIssue();
        failedIssue.setId(90L);
        failedIssue.setInvoice(failed);
        failedIssue.setIssueCode("EXTRACTION_FAILED");
        failedIssue.setSeverity(ValidationSeverity.ERROR);
        failedIssue.setResolved(false);

        when(invoiceRepository.findById(20L)).thenReturn(Optional.of(failed));
        when(validationIssueRepository.findByInvoiceId(20L)).thenReturn(List.of(failedIssue));
        when(invoiceValidationService.validateInvoice(20L))
                .thenReturn(createValidationResult(20L, InvoiceStatus.NEEDS_REVIEW, 0, 1));

        InvoiceUpdateDto manualEntry = buildUpdateFromInvoice(failed);
        manualEntry.setVendorName("Manual Vendor Ltd");

        InvoiceResponseDto response = reviewService.updateInvoice(20L, manualEntry);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, failed.getStatus());
        assertTrue(failedIssue.isResolved());
        assertEquals(InvoiceStatus.NEEDS_REVIEW, response.getValidationResult().getStatus());
        verify(invoiceValidationService).validateInvoice(20L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AuditLog>> logCaptor = ArgumentCaptor.forClass(List.class);
        verify(auditLogRepository).saveAll(logCaptor.capture());
        assertTrue(logCaptor.getValue().stream().anyMatch(l -> "MANUAL_ENTRY_SAVED".equals(l.getAction())));
    }

    private Invoice createInvoice(Long id, InvoiceStatus status, Long version) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setVendorName("Acme Supplies");
        invoice.setNormalizedVendorName("acme supplies");
        invoice.setInvoiceNumber("INV-0042");
        invoice.setNormalizedInvoiceNumber("INV-0042");
        invoice.setInvoiceDate(LocalDate.of(2026, 12, 15));
        invoice.setDueDate(LocalDate.of(2027, 1, 15));
        invoice.setCurrency("USD");
        invoice.setSubtotal(new BigDecimal("200.00"));
        invoice.setTaxAmount(new BigDecimal("20.00"));
        invoice.setDiscountAmount(new BigDecimal("10.00"));
        invoice.setTotalAmount(new BigDecimal("210.00"));
        invoice.setStatus(status);
        invoice.setVersion(version);
        return invoice;
    }

    private InvoiceUpdateDto buildUpdateFromInvoice(Invoice invoice) {
        InvoiceUpdateDto dto = new InvoiceUpdateDto();
        dto.setVersion(invoice.getVersion());
        dto.setVendorName(invoice.getVendorName());
        dto.setInvoiceNumber(invoice.getInvoiceNumber());
        dto.setInvoiceDate(invoice.getInvoiceDate());
        dto.setDueDate(invoice.getDueDate());
        dto.setCurrency(invoice.getCurrency());
        dto.setSubtotal(invoice.getSubtotal());
        dto.setTaxAmount(invoice.getTaxAmount());
        dto.setDiscountAmount(invoice.getDiscountAmount());
        dto.setTotalAmount(invoice.getTotalAmount());
        return dto;
    }

    private ValidationResultDto createValidationResult(Long id, InvoiceStatus status, long errors, long warnings) {
        ValidationResultDto dto = new ValidationResultDto();
        dto.setInvoiceId(id);
        dto.setStatus(status);
        dto.setErrorCount(errors);
        dto.setWarningCount(warnings);
        dto.setReadyForApproval(status == InvoiceStatus.READY_FOR_APPROVAL && errors == 0 && warnings == 0);
        return dto;
    }
}
