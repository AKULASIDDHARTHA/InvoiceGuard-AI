package com.invoiceguard.service;

import com.invoiceguard.dto.InvoiceExtractionDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.LineItemExtractionDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.enums.ValidationSeverity;
import com.invoiceguard.exception.ExtractionException;
import com.invoiceguard.exception.InvalidInvoiceStateException;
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
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceExtractionServiceTest {

    @Mock
    private InvoiceRepository invoiceRepository;

    @Mock
    private InvoiceItemRepository invoiceItemRepository;

    @Mock
    private ValidationIssueRepository validationIssueRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    @Mock
    private GeminiService geminiService;

    @Mock
    private InvoiceValidationService invoiceValidationService;

    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-30T16:00:00Z"),
            ZoneOffset.UTC
    );

    private InvoiceExtractionService extractionService;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager noOpTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        // Direct (same-thread) executor keeps unit tests deterministic
        ExecutorService directExecutor = new java.util.concurrent.AbstractExecutorService() {
            @Override public void shutdown() {}
            @Override public List<Runnable> shutdownNow() { return List.of(); }
            @Override public boolean isShutdown() { return false; }
            @Override public boolean isTerminated() { return false; }
            @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
            @Override public void execute(Runnable command) { command.run(); }
        };
        extractionService = new InvoiceExtractionService(
                invoiceRepository,
                invoiceItemRepository,
                validationIssueRepository,
                auditLogRepository,
                geminiService,
                invoiceValidationService,
                new TransactionTemplate(noOpTxManager),
                directExecutor,
                FIXED_CLOCK,
                12
        );
    }

    @Test
    void extractAfterUploadSavesFieldsAndMultipleLineItems() {
        Invoice invoice = createInvoice(1L, InvoiceStatus.UPLOADED, "/safe/uploads/1.pdf");
        InvoiceExtractionDto dto = buildFullExtraction();

        when(invoiceRepository.findById(1L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/1.pdf")).thenReturn(dto);
        when(invoiceItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(validationIssueRepository.findByInvoiceId(1L)).thenReturn(List.of());

        InvoiceResponseDto response = extractionService.extractAfterUpload(1L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, response.getStatus());
        assertEquals("Acme Corp.", response.getVendorName());
        assertEquals("acme corp.", invoice.getNormalizedVendorName());
        assertEquals("00123", response.getInvoiceNumber());
        assertEquals("00123", invoice.getNormalizedInvoiceNumber());
        assertEquals("USD", response.getCurrency());
        assertEquals(new BigDecimal("110.00"), response.getTotalAmount());
        assertEquals(2, response.getLineItems().size());
        assertTrue(response.getValidationIssues().isEmpty());
        verify(invoiceItemRepository).deleteByInvoiceId(1L);
        verify(auditLogRepository, atLeastOnce()).save(any(AuditLog.class));
        verify(invoiceValidationService).validateInvoice(1L);
    }

    @Test
    void extractWithMissingInvoiceNumberRecordsValidationIssue() {
        Invoice invoice = createInvoice(2L, InvoiceStatus.UPLOADED, "/safe/uploads/2.pdf");
        InvoiceExtractionDto dto = buildFullExtraction();
        dto.setInvoiceNumber(null);
        dto.setMissingFields(List.of("invoiceNumber"));

        when(invoiceRepository.findById(2L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/2.pdf")).thenReturn(dto);
        when(invoiceItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(validationIssueRepository.findByInvoiceId(2L)).thenReturn(List.of());
        when(validationIssueRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        InvoiceResponseDto response = extractionService.extractAfterUpload(2L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, response.getStatus());
        assertNull(response.getInvoiceNumber());
        assertEquals(1, response.getValidationIssues().size());
        assertEquals("MISSING_FIELD", response.getValidationIssues().get(0).getIssueCode());
        assertEquals("invoiceNumber", response.getValidationIssues().get(0).getFieldName());
    }

    @Test
    void extractWithUncertainInvoiceDateFlagsIssueWithoutGuessing() {
        Invoice invoice = createInvoice(3L, InvoiceStatus.UPLOADED, "/safe/uploads/3.pdf");
        InvoiceExtractionDto dto = buildFullExtraction();
        dto.setInvoiceDate(null);
        dto.setUncertainFields(List.of("invoiceDate"));

        when(invoiceRepository.findById(3L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/3.pdf")).thenReturn(dto);
        when(invoiceItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(validationIssueRepository.findByInvoiceId(3L)).thenReturn(List.of());
        when(validationIssueRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        InvoiceResponseDto response = extractionService.extractAfterUpload(3L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, response.getStatus());
        assertNull(response.getInvoiceDate());
        assertEquals(1, response.getValidationIssues().size());
        assertEquals("UNCERTAIN_FIELD", response.getValidationIssues().get(0).getIssueCode());
        assertEquals("invoiceDate", response.getValidationIssues().get(0).getFieldName());
    }

    @Test
    void extractFailureSetsExtractionFailedAndPreservesInvoice() {
        Invoice invoice = createInvoice(4L, InvoiceStatus.UPLOADED, "/safe/uploads/4.pdf");

        when(invoiceRepository.findById(4L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/4.pdf"))
                .thenThrow(new ExtractionException("Gemini API rate limit exceeded.", HttpStatus.TOO_MANY_REQUESTS));
        when(validationIssueRepository.findByInvoiceId(4L)).thenReturn(List.of());
        when(validationIssueRepository.save(any(ValidationIssue.class))).thenAnswer(inv -> inv.getArgument(0));

        InvoiceResponseDto response = extractionService.extractAfterUpload(4L);

        assertEquals(InvoiceStatus.EXTRACTION_FAILED, response.getStatus());
        assertEquals(1, response.getValidationIssues().size());
        assertEquals("EXTRACTION_FAILED", response.getValidationIssues().get(0).getIssueCode());
        assertEquals(ValidationSeverity.ERROR, response.getValidationIssues().get(0).getSeverity());
        assertNotNull(response.getMessage());
        assertTrue(response.getMessage().contains("retry-extraction"));
    }

    @Test
    void retryAfterExtractionFailedReplacesLineItemsWithoutDuplicates() {
        Invoice invoice = createInvoice(5L, InvoiceStatus.EXTRACTION_FAILED, "/safe/uploads/5.pdf");
        InvoiceExtractionDto dto = buildFullExtraction();

        when(invoiceRepository.findById(5L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/5.pdf")).thenReturn(dto);
        when(invoiceItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(validationIssueRepository.findByInvoiceId(5L)).thenReturn(List.of());

        InvoiceResponseDto response = extractionService.startExtractionAsync(5L, true);

        assertEquals(InvoiceStatus.PROCESSING, response.getStatus());
        assertEquals(InvoiceStatus.NEEDS_REVIEW, invoice.getStatus());
        // Must clear existing items before saving fresh items
        verify(invoiceItemRepository).deleteByInvoiceId(5L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InvoiceItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(invoiceItemRepository).saveAll(itemsCaptor.capture());
        assertEquals(2, itemsCaptor.getValue().size());
    }

    @Test
    void retryRejectedForApprovedAndDuplicateInvoices() {
        Invoice approved = createInvoice(6L, InvoiceStatus.APPROVED, "/safe/uploads/6.pdf");
        Invoice duplicate = createInvoice(7L, InvoiceStatus.DUPLICATE, "/safe/uploads/7.pdf");

        when(invoiceRepository.findById(6L)).thenReturn(Optional.of(approved));
        when(invoiceRepository.findById(7L)).thenReturn(Optional.of(duplicate));

        assertThrows(InvalidInvoiceStateException.class, () -> extractionService.startExtractionAsync(6L, true));
        assertThrows(InvalidInvoiceStateException.class, () -> extractionService.startExtractionAsync(7L, true));
        verify(geminiService, never()).extractInvoiceData(any());
    }

    @Test
    void preventsDuplicateSimultaneousExtractionJobsForSameInvoice() throws Exception {
        ExecutorService realExecutor = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            PlatformTransactionManager noOpTx = new PlatformTransactionManager() {
                @Override public TransactionStatus getTransaction(TransactionDefinition def) { return new SimpleTransactionStatus(); }
                @Override public void commit(TransactionStatus status) {}
                @Override public void rollback(TransactionStatus status) {}
            };
            InvoiceExtractionService asyncService = new InvoiceExtractionService(
                    invoiceRepository,
                    invoiceItemRepository,
                    validationIssueRepository,
                    auditLogRepository,
                    geminiService,
                    invoiceValidationService,
                    new TransactionTemplate(noOpTx),
                    realExecutor,
                    FIXED_CLOCK,
                    12
            );

            Invoice invoice = createInvoice(8L, InvoiceStatus.UPLOADED, "/safe/uploads/8.pdf");
            when(invoiceRepository.findById(8L)).thenReturn(Optional.of(invoice));
            when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
            when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
            when(validationIssueRepository.findByInvoiceId(8L)).thenReturn(List.of());
            when(geminiService.extractInvoiceData("/safe/uploads/8.pdf")).thenAnswer(inv -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return buildFullExtraction();
            });

            InvoiceResponseDto first = asyncService.startExtractionAsync(8L, false);
            assertEquals(InvoiceStatus.PROCESSING, first.getStatus());
            assertTrue(started.await(2, TimeUnit.SECONDS));

            // Second simultaneous call must be rejected while first job is active
            assertThrows(InvalidInvoiceStateException.class, () -> asyncService.startExtractionAsync(8L, true));

            release.countDown();
            realExecutor.shutdown();
            assertTrue(realExecutor.awaitTermination(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            realExecutor.shutdownNow();
            realExecutor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void allowsRecoveryOfStalledProcessingInvoice() {
        Invoice stalled = createInvoice(9L, InvoiceStatus.PROCESSING, "/safe/uploads/9.pdf");
        stalled.setUpdatedAt(LocalDateTime.now(FIXED_CLOCK).minusMinutes(15)); // > 12 min threshold

        when(invoiceRepository.findById(9L)).thenReturn(Optional.of(stalled));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/9.pdf")).thenReturn(buildFullExtraction());
        when(invoiceItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(validationIssueRepository.findByInvoiceId(9L)).thenReturn(List.of());

        InvoiceResponseDto response = extractionService.startExtractionAsync(9L, true);
        assertEquals(InvoiceStatus.PROCESSING, response.getStatus());
        assertEquals(InvoiceStatus.NEEDS_REVIEW, stalled.getStatus());
    }

    @Test
    void successfulRetryMarksOldExtractionFailureResolvedWithoutDeletingHistory() {
        Invoice invoice = createInvoice(10L, InvoiceStatus.EXTRACTION_FAILED, "/safe/uploads/10.pdf");
        ValidationIssue oldFailure = new ValidationIssue();
        oldFailure.setId(500L);
        oldFailure.setInvoice(invoice);
        oldFailure.setIssueCode("EXTRACTION_FAILED");
        oldFailure.setMessage("Gemini AI request timed out after 120s.");
        oldFailure.setSeverity(ValidationSeverity.ERROR);
        oldFailure.setResolved(false);

        when(invoiceRepository.findById(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(geminiService.extractInvoiceData("/safe/uploads/10.pdf")).thenReturn(buildFullExtraction());
        when(invoiceItemRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(validationIssueRepository.findByInvoiceId(10L)).thenReturn(List.of(oldFailure));

        extractionService.startExtractionAsync(10L, true);

        assertTrue(oldFailure.isResolved());
        assertNotNull(oldFailure.getAcknowledgedAt());
        verify(validationIssueRepository, never()).deleteAll(List.of(oldFailure));
        verify(validationIssueRepository).saveAll(List.of(oldFailure));
    }

    private Invoice createInvoice(Long id, InvoiceStatus status, String filePath) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setStatus(status);
        invoice.setFilePath(filePath);
        invoice.setOriginalFileName("sample.pdf");
        return invoice;
    }

    private InvoiceExtractionDto buildFullExtraction() {
        LineItemExtractionDto item1 = new LineItemExtractionDto();
        item1.setDescription("Hosting");
        item1.setQuantity(new BigDecimal("1"));
        item1.setUnitPrice(new BigDecimal("60.00"));
        item1.setTotalPrice(new BigDecimal("60.00"));

        LineItemExtractionDto item2 = new LineItemExtractionDto();
        item2.setDescription("Support");
        item2.setQuantity(new BigDecimal("2"));
        item2.setUnitPrice(new BigDecimal("20.00"));
        item2.setTotalPrice(new BigDecimal("40.00"));

        InvoiceExtractionDto dto = new InvoiceExtractionDto();
        dto.setVendorName("Acme Corp.");
        dto.setInvoiceNumber("00123");
        dto.setInvoiceDate(LocalDate.of(2026, 12, 1));
        dto.setDueDate(LocalDate.of(2026, 12, 31));
        dto.setCurrency("usd");
        dto.setSubtotal(new BigDecimal("100.00"));
        dto.setTaxAmount(new BigDecimal("10.00"));
        dto.setDiscountAmount(BigDecimal.ZERO);
        dto.setTotalAmount(new BigDecimal("110.00"));
        dto.setLineItems(List.of(item1, item2));
        return dto;
    }
}
