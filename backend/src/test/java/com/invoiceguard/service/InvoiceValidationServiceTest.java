package com.invoiceguard.service;

import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.entity.InvoiceItem;
import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.enums.ValidationSeverity;
import com.invoiceguard.repository.AuditLogRepository;
import com.invoiceguard.repository.InvoiceItemRepository;
import com.invoiceguard.repository.InvoiceRepository;
import com.invoiceguard.repository.ValidationIssueRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceValidationServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-30T10:00:00Z"),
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

    private InvoiceValidationService validationService;

    @BeforeEach
    void setUp() {
        validationService = new InvoiceValidationService(
                invoiceRepository,
                invoiceItemRepository,
                validationIssueRepository,
                auditLogRepository,
                FIXED_CLOCK,
                new BigDecimal("0.01")
        );

        lenient().when(validationIssueRepository.saveAll(anyList()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(invoiceRepository.save(any(Invoice.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(invoiceRepository.findByNormalizedVendorNameAndNormalizedInvoiceNumber(any(), any()))
                .thenReturn(List.of());
        lenient().when(invoiceRepository.findPotentialDuplicates(any(), any(), any(), any(), any()))
                .thenReturn(List.of());
    }

    @Test
    void validInvoiceBecomesReadyForApproval() {
        Invoice invoice = createValidInvoice(1L);
        List<InvoiceItem> items = createValidItems(invoice);
        mockInvoiceLoad(invoice, items, List.of());

        ValidationResultDto result = validationService.validateInvoice(1L);

        assertEquals(InvoiceStatus.READY_FOR_APPROVAL, result.getStatus());
        assertEquals(0, result.getErrorCount());
        assertEquals(0, result.getWarningCount());
        assertTrue(result.isReadyForApproval());
        assertEquals(new BigDecimal("200.00"), result.getCalculatedSubtotal());
        assertEquals(new BigDecimal("210.00"), result.getCalculatedGrandTotal());
        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    void missingVendorNameCreatesBlockingError() {
        Invoice invoice = createValidInvoice(2L);
        invoice.setVendorName(null);
        invoice.setNormalizedVendorName(null);
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(2L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertFalse(result.isReadyForApproval());
        assertTrue(hasIssue(result, "MISSING_VENDOR", ValidationSeverity.ERROR));
    }

    @Test
    void missingInvoiceNumberCreatesBlockingError() {
        Invoice invoice = createValidInvoice(3L);
        invoice.setInvoiceNumber("   ");
        invoice.setNormalizedInvoiceNumber(null);
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(3L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "MISSING_INVOICE_NUMBER", ValidationSeverity.ERROR));
    }

    @Test
    void incorrectLineItemCalculationIncludesPosition() {
        Invoice invoice = createValidInvoice(4L);
        List<InvoiceItem> items = createValidItems(invoice);
        items.get(1).setTotalPrice(new BigDecimal("99.00")); // should be 100.00
        mockInvoiceLoad(invoice, items, List.of());

        ValidationResultDto result = validationService.validateInvoice(4L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(result.getValidationIssues().stream()
                .anyMatch(i -> "LINE_ITEM_MISMATCH".equals(i.getIssueCode())
                        && i.getSeverity() == ValidationSeverity.ERROR
                        && i.getMessage().contains("#2")));
    }

    @Test
    void incorrectSubtotalCreatesError() {
        Invoice invoice = createValidInvoice(5L);
        invoice.setSubtotal(new BigDecimal("190.00")); // line items sum to 200.00
        invoice.setTotalAmount(new BigDecimal("200.00"));
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(5L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "SUBTOTAL_MISMATCH", ValidationSeverity.ERROR));
    }

    @Test
    void incorrectGrandTotalCreatesError() {
        Invoice invoice = createValidInvoice(6L);
        invoice.setTotalAmount(new BigDecimal("250.00")); // expected 210.00
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(6L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "TOTAL_MISMATCH", ValidationSeverity.ERROR));
    }

    @Test
    void invalidDueDateCreatesWarning() {
        Invoice invoice = createValidInvoice(7L);
        invoice.setInvoiceDate(LocalDate.of(2026, 12, 15));
        invoice.setDueDate(LocalDate.of(2026, 12, 10));
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(7L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "INVALID_DUE_DATE", ValidationSeverity.WARNING));
    }

    @Test
    void futureInvoiceDateCreatesWarningUsingInjectedClock() {
        Invoice invoice = createValidInvoice(8L);
        invoice.setInvoiceDate(LocalDate.of(2027, 1, 5)); // after FIXED_CLOCK (2026-12-30)
        invoice.setDueDate(LocalDate.of(2027, 1, 20));
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(8L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "FUTURE_INVOICE_DATE", ValidationSeverity.WARNING));
    }

    @Test
    void missingTaxOrDiscountDoesNotAssumeZero() {
        Invoice invoice = createValidInvoice(9L);
        invoice.setTaxAmount(null);
        invoice.setDiscountAmount(null);
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(9L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "UNVERIFIABLE_CALCULATION", ValidationSeverity.WARNING));
        assertFalse(hasIssue(result, "TOTAL_MISMATCH", ValidationSeverity.ERROR));
    }

    @Test
    void roundingToleranceAllowsSmallDifferenceAndRejectsLarger() {
        Invoice withinTolerance = createValidInvoice(10L);
        withinTolerance.setTotalAmount(new BigDecimal("210.01")); // diff = 0.01 == tolerance
        mockInvoiceLoad(withinTolerance, createValidItems(withinTolerance), List.of());

        ValidationResultDto okResult = validationService.validateInvoice(10L);
        assertEquals(InvoiceStatus.READY_FOR_APPROVAL, okResult.getStatus());
        assertEquals(0, okResult.getErrorCount());

        Invoice outsideTolerance = createValidInvoice(11L);
        outsideTolerance.setTotalAmount(new BigDecimal("210.02")); // diff = 0.02 > tolerance
        mockInvoiceLoad(outsideTolerance, createValidItems(outsideTolerance), List.of());

        ValidationResultDto failResult = validationService.validateInvoice(11L);
        assertEquals(InvoiceStatus.NEEDS_REVIEW, failResult.getStatus());
        assertTrue(hasIssue(failResult, "TOTAL_MISMATCH", ValidationSeverity.ERROR));
    }

    @Test
    void confirmedDuplicateSetsDuplicateStatusAndIncludesExistingId() {
        Invoice invoice = createValidInvoice(12L);
        Invoice approved = createValidInvoice(3L);
        approved.setStatus(InvoiceStatus.APPROVED);

        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());
        when(invoiceRepository.findByNormalizedVendorNameAndNormalizedInvoiceNumber("acme supplies", "INV-0042"))
                .thenReturn(List.of(approved));

        ValidationResultDto result = validationService.validateInvoice(12L);

        assertEquals(InvoiceStatus.DUPLICATE, result.getStatus());
        assertFalse(result.isReadyForApproval());
        assertTrue(result.getValidationIssues().stream()
                .anyMatch(i -> "CONFIRMED_DUPLICATE".equals(i.getIssueCode())
                        && i.getSeverity() == ValidationSeverity.ERROR
                        && i.getMessage().contains("3")));
    }

    @Test
    void possibleDuplicateWithDifferentInvoiceNumberCreatesWarning() {
        Invoice invoice = createValidInvoice(13L);
        Invoice similar = createValidInvoice(4L);
        similar.setInvoiceNumber("INV-0099");
        similar.setNormalizedInvoiceNumber("INV-0099");

        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());
        when(invoiceRepository.findPotentialDuplicates(
                "acme supplies",
                new BigDecimal("210.00"),
                "USD",
                invoice.getInvoiceDate(),
                13L
        )).thenReturn(List.of(similar));

        ValidationResultDto result = validationService.validateInvoice(13L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(result.getValidationIssues().stream()
                .anyMatch(i -> "POSSIBLE_DUPLICATE".equals(i.getIssueCode())
                        && i.getSeverity() == ValidationSeverity.WARNING
                        && i.getMessage().contains("4")));
    }

    @Test
    void excludesCurrentInvoiceFromDuplicateChecks() {
        Invoice invoice = createValidInvoice(14L);
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());
        when(invoiceRepository.findByNormalizedVendorNameAndNormalizedInvoiceNumber("acme supplies", "INV-0042"))
                .thenReturn(List.of(invoice));
        when(invoiceRepository.findPotentialDuplicates(any(), any(), any(), any(), any()))
                .thenReturn(List.of(invoice));

        ValidationResultDto result = validationService.validateInvoice(14L);

        assertEquals(InvoiceStatus.READY_FOR_APPROVAL, result.getStatus());
        assertEquals(0, result.getErrorCount());
        assertEquals(0, result.getWarningCount());
    }

    @Test
    void repeatedValidationUpdatesExistingIssueAndResolvesOutdatedOnes() {
        Invoice invoice = createValidInvoice(15L); // vendorName is valid now
        ValidationIssue existingVendorIssue = new ValidationIssue();
        existingVendorIssue.setId(100L);
        existingVendorIssue.setInvoice(invoice);
        existingVendorIssue.setFieldName("vendorName");
        existingVendorIssue.setIssueCode("MISSING_VENDOR");
        existingVendorIssue.setMessage("Old message");
        existingVendorIssue.setSeverity(ValidationSeverity.ERROR);
        existingVendorIssue.setResolved(false);

        ValidationIssue existingTotalIssue = new ValidationIssue();
        existingTotalIssue.setId(101L);
        existingTotalIssue.setInvoice(invoice);
        existingTotalIssue.setFieldName("totalAmount");
        existingTotalIssue.setIssueCode("TOTAL_MISMATCH");
        existingTotalIssue.setMessage("Old mismatch");
        existingTotalIssue.setSeverity(ValidationSeverity.ERROR);
        existingTotalIssue.setResolved(false);

        invoice.setTotalAmount(new BigDecimal("250.00")); // still mismatched

        mockInvoiceLoad(invoice, createValidItems(invoice), List.of(existingVendorIssue, existingTotalIssue));

        ValidationResultDto result = validationService.validateInvoice(15L);

        // Old MISSING_VENDOR resolved, TOTAL_MISMATCH updated in place (no duplicate row)
        assertTrue(existingVendorIssue.isResolved());
        assertFalse(existingTotalIssue.isResolved());
        assertEquals(2, result.getValidationIssues().size());
        assertEquals(1, result.getErrorCount());
    }

    @Test
    void preservesExistingUnresolvedAiExtractionWarnings() {
        Invoice invoice = createValidInvoice(16L);
        ValidationIssue aiWarning = new ValidationIssue();
        aiWarning.setId(200L);
        aiWarning.setInvoice(invoice);
        aiWarning.setFieldName("vendorName");
        aiWarning.setIssueCode("UNCERTAIN_FIELD");
        aiWarning.setMessage("Low print clarity on vendor name.");
        aiWarning.setSeverity(ValidationSeverity.WARNING);
        aiWarning.setResolved(false);

        mockInvoiceLoad(invoice, createValidItems(invoice), List.of(aiWarning));

        ValidationResultDto result = validationService.validateInvoice(16L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertFalse(aiWarning.isResolved());
        assertTrue(hasIssue(result, "UNCERTAIN_FIELD", ValidationSeverity.WARNING));
        assertEquals(1, result.getWarningCount());
    }

    @Test
    void doesNotOverwriteProtectedStatuses() {
        Invoice approved = createValidInvoice(17L);
        approved.setStatus(InvoiceStatus.APPROVED);
        approved.setVendorName(null);
        mockInvoiceLoad(approved, createValidItems(approved), List.of());

        ValidationResultDto result = validationService.validateInvoice(17L);

        assertEquals(InvoiceStatus.APPROVED, result.getStatus());
        assertEquals(InvoiceStatus.APPROVED, approved.getStatus());
    }

    @Test
    void flagsAmbiguousCurrencySymbolWithoutGuessing() {
        Invoice invoice = createValidInvoice(18L);
        invoice.setCurrency("$");
        mockInvoiceLoad(invoice, createValidItems(invoice), List.of());

        ValidationResultDto result = validationService.validateInvoice(18L);

        assertEquals(InvoiceStatus.NEEDS_REVIEW, result.getStatus());
        assertTrue(hasIssue(result, "AMBIGUOUS_CURRENCY", ValidationSeverity.WARNING));
    }

    @Test
    void preservesAcknowledgedDeterministicWarningAcrossRevalidation() {
        Invoice invoice = createValidInvoice(19L);
        invoice.setDueDate(null);

        ValidationIssue ackedMissingDue = new ValidationIssue();
        ackedMissingDue.setId(300L);
        ackedMissingDue.setInvoice(invoice);
        ackedMissingDue.setFieldName("dueDate");
        ackedMissingDue.setIssueCode("MISSING_DUE_DATE");
        ackedMissingDue.setMessage("Payment due date is missing.");
        ackedMissingDue.setSeverity(ValidationSeverity.WARNING);
        ackedMissingDue.setResolved(true);
        ackedMissingDue.setAcknowledgedBy("demo-clerk");
        ackedMissingDue.setAcknowledgementReason("Due on receipt confirmed");
        ackedMissingDue.setAcknowledgedAt(java.time.LocalDateTime.now(FIXED_CLOCK));

        mockInvoiceLoad(invoice, createValidItems(invoice), List.of(ackedMissingDue));

        ValidationResultDto result = validationService.validateInvoice(19L);

        assertEquals(InvoiceStatus.READY_FOR_APPROVAL, result.getStatus());
        assertTrue(ackedMissingDue.isResolved());
        assertEquals(0, result.getWarningCount());
        assertTrue(result.isReadyForApproval());
    }

    private void mockInvoiceLoad(Invoice invoice, List<InvoiceItem> items, List<ValidationIssue> issues) {
        when(invoiceRepository.findById(invoice.getId())).thenReturn(Optional.of(invoice));
        when(invoiceItemRepository.findByInvoiceId(invoice.getId())).thenReturn(items);
        when(validationIssueRepository.findByInvoiceId(invoice.getId())).thenReturn(issues);
    }

    private Invoice createValidInvoice(Long id) {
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
        invoice.setStatus(InvoiceStatus.NEEDS_REVIEW);
        return invoice;
    }

    private List<InvoiceItem> createValidItems(Invoice invoice) {
        InvoiceItem item1 = new InvoiceItem();
        item1.setInvoice(invoice);
        item1.setDescription("Paper");
        item1.setQuantity(new BigDecimal("2"));
        item1.setUnitPrice(new BigDecimal("50.00"));
        item1.setTotalPrice(new BigDecimal("100.00"));

        InvoiceItem item2 = new InvoiceItem();
        item2.setInvoice(invoice);
        item2.setDescription("Toner");
        item2.setQuantity(new BigDecimal("1"));
        item2.setUnitPrice(new BigDecimal("100.00"));
        item2.setTotalPrice(new BigDecimal("100.00"));

        return List.of(item1, item2);
    }

    private boolean hasIssue(ValidationResultDto result, String code, ValidationSeverity severity) {
        return result.getValidationIssues().stream()
                .anyMatch(i -> !i.isResolved() && code.equals(i.getIssueCode()) && i.getSeverity() == severity);
    }
}
