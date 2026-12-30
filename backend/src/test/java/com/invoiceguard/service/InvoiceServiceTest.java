package com.invoiceguard.service;

import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.entity.AuditLog;
import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.exception.InvalidFileException;
import com.invoiceguard.exception.InvoiceNotFoundException;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {

    private static final byte[] VALID_PDF_BYTES = "%PDF-1.4\n%sample invoice".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01
    };

    @Mock
    private InvoiceRepository invoiceRepository;

    @Mock
    private InvoiceItemRepository invoiceItemRepository;

    @Mock
    private ValidationIssueRepository validationIssueRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    @Mock
    private FileStorageService fileStorageService;

    @Mock
    private InvoiceExtractionService invoiceExtractionService;

    @Mock
    private InvoiceValidationService invoiceValidationService;

    private InvoiceService invoiceService;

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
        invoiceService = new InvoiceService(
                invoiceRepository,
                invoiceItemRepository,
                validationIssueRepository,
                auditLogRepository,
                fileStorageService,
                invoiceExtractionService,
                invoiceValidationService,
                new TransactionTemplate(noOpTxManager)
        );
    }

    @Test
    void uploadValidPdfTriggersAutomaticExtraction() {
        MockMultipartFile file = new MockMultipartFile("file", "acme.pdf", "application/pdf", VALID_PDF_BYTES);
        String hash = "a".repeat(64);

        InvoiceResponseDto processingResponse = new InvoiceResponseDto();
        processingResponse.setId(10L);
        processingResponse.setOriginalFileName("acme.pdf");
        processingResponse.setStatus(InvoiceStatus.PROCESSING);
        processingResponse.setDuplicateDetected(false);

        when(fileStorageService.validateFile(file)).thenReturn(new FileStorageService.ValidatedFile("acme.pdf", "pdf"));
        when(fileStorageService.calculateSha256(file)).thenReturn(hash);
        when(invoiceRepository.findByFileHash(hash)).thenReturn(List.of());
        when(fileStorageService.storeFile(file, "pdf")).thenReturn("/safe/uploads/uuid.pdf");
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(invocation -> {
            Invoice inv = invocation.getArgument(0);
            inv.setId(10L);
            return inv;
        });
        when(invoiceExtractionService.startExtractionAsync(10L, false)).thenReturn(processingResponse);

        InvoiceResponseDto response = invoiceService.uploadInvoice(file);

        assertEquals(10L, response.getId());
        assertEquals(InvoiceStatus.PROCESSING, response.getStatus());
        assertFalse(response.isDuplicateDetected());
        verify(invoiceExtractionService).startExtractionAsync(10L, false);

        ArgumentCaptor<AuditLog> auditCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(auditCaptor.capture());
        assertEquals("UPLOADED", auditCaptor.getValue().getAction());
    }

    @Test
    void uploadValidImageInvoiceTriggersExtraction() {
        MockMultipartFile file = new MockMultipartFile("file", "scan.png", "image/png", VALID_PNG_BYTES);
        String hash = "b".repeat(64);

        InvoiceResponseDto processingResponse = new InvoiceResponseDto();
        processingResponse.setId(11L);
        processingResponse.setOriginalFileName("scan.png");
        processingResponse.setStatus(InvoiceStatus.PROCESSING);

        when(fileStorageService.validateFile(file)).thenReturn(new FileStorageService.ValidatedFile("scan.png", "png"));
        when(fileStorageService.calculateSha256(file)).thenReturn(hash);
        when(invoiceRepository.findByFileHash(hash)).thenReturn(List.of());
        when(fileStorageService.storeFile(file, "png")).thenReturn("/safe/uploads/uuid.png");
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(invocation -> {
            Invoice inv = invocation.getArgument(0);
            inv.setId(11L);
            return inv;
        });
        when(invoiceExtractionService.startExtractionAsync(11L, false)).thenReturn(processingResponse);

        InvoiceResponseDto response = invoiceService.uploadInvoice(file);

        assertEquals(11L, response.getId());
        assertEquals("scan.png", response.getOriginalFileName());
        assertEquals(InvoiceStatus.PROCESSING, response.getStatus());
        verify(invoiceExtractionService).startExtractionAsync(11L, false);
    }

    @Test
    void uploadEmptyFileThrowsWithoutSaving() {
        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);
        when(fileStorageService.validateFile(emptyFile))
                .thenThrow(new InvalidFileException("Uploaded file must not be empty.", HttpStatus.BAD_REQUEST));

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> invoiceService.uploadInvoice(emptyFile));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verify(invoiceRepository, never()).save(any());
        verify(fileStorageService, never()).storeFile(any(), any());
        verify(invoiceExtractionService, never()).startExtractionAsync(any(), anyBoolean());
    }

    @Test
    void uploadUnsupportedFileThrowsWithoutSaving() {
        MockMultipartFile badFile = new MockMultipartFile("file", "doc.docx", "application/octet-stream", new byte[]{1, 2, 3});
        when(fileStorageService.validateFile(badFile))
                .thenThrow(new InvalidFileException("Unsupported file type.", HttpStatus.UNSUPPORTED_MEDIA_TYPE));

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> invoiceService.uploadInvoice(badFile));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ex.getStatus());
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void uploadOversizedFileThrowsWithoutSaving() {
        MockMultipartFile bigFile = new MockMultipartFile("file", "big.pdf", "application/pdf", VALID_PDF_BYTES);
        when(fileStorageService.validateFile(bigFile))
                .thenThrow(new InvalidFileException("File size exceeds limit.", HttpStatus.CONTENT_TOO_LARGE));

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> invoiceService.uploadInvoice(bigFile));

        assertEquals(HttpStatus.CONTENT_TOO_LARGE, ex.getStatus());
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void uploadIdenticalFileMarksDuplicateAndSkipsAiExtraction() {
        MockMultipartFile file = new MockMultipartFile("file", "acme-copy.pdf", "application/pdf", VALID_PDF_BYTES);
        String hash = "c".repeat(64);

        Invoice existing = new Invoice();
        existing.setId(5L);
        existing.setFileHash(hash);
        existing.setStatus(InvoiceStatus.UPLOADED);

        when(fileStorageService.validateFile(file)).thenReturn(new FileStorageService.ValidatedFile("acme-copy.pdf", "pdf"));
        when(fileStorageService.calculateSha256(file)).thenReturn(hash);
        when(invoiceRepository.findByFileHash(hash)).thenReturn(List.of(existing));
        when(fileStorageService.storeFile(file, "pdf")).thenReturn("/safe/uploads/uuid-copy.pdf");
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(invocation -> {
            Invoice inv = invocation.getArgument(0);
            inv.setId(12L);
            return inv;
        });

        InvoiceResponseDto response = invoiceService.uploadInvoice(file);

        assertEquals(12L, response.getId());
        assertEquals(InvoiceStatus.DUPLICATE, response.getStatus());
        assertTrue(response.isDuplicateDetected());
        assertEquals(5L, response.getDuplicateOfInvoiceId());
        assertNotNull(response.getMessage());
        assertTrue(response.getMessage().contains("5"));
        assertEquals(InvoiceStatus.UPLOADED, existing.getStatus());
        // Duplicate invoice MUST skip Gemini extraction
        verify(invoiceExtractionService, never()).startExtractionAsync(any(), anyBoolean());

        ArgumentCaptor<AuditLog> auditCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(auditCaptor.capture());
        assertEquals("DUPLICATE_UPLOADED", auditCaptor.getValue().getAction());
    }

    @Test
    void uploadCleansUpStoredFileWhenDatabaseSaveFails() {
        MockMultipartFile file = new MockMultipartFile("file", "acme.pdf", "application/pdf", VALID_PDF_BYTES);
        String hash = "d".repeat(64);
        String storedPath = "/safe/uploads/orphan.pdf";

        when(fileStorageService.validateFile(file)).thenReturn(new FileStorageService.ValidatedFile("acme.pdf", "pdf"));
        when(fileStorageService.calculateSha256(file)).thenReturn(hash);
        when(invoiceRepository.findByFileHash(hash)).thenReturn(List.of());
        when(fileStorageService.storeFile(file, "pdf")).thenReturn(storedPath);
        when(invoiceRepository.save(any(Invoice.class))).thenThrow(new RuntimeException("DB error"));

        assertThrows(RuntimeException.class, () -> invoiceService.uploadInvoice(file));
        verify(fileStorageService).deleteFileSilently(storedPath);
        verify(invoiceExtractionService, never()).startExtractionAsync(any(), anyBoolean());
    }

    @Test
    void getInvoiceByIdThrowsWhenNotFound() {
        when(invoiceRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(InvoiceNotFoundException.class, () -> invoiceService.getInvoiceById(999L));
    }

    @Test
    void getInvoiceFileReturnsBytesMimeTypeAndSanitizedFilename() {
        Invoice invoice = new Invoice();
        invoice.setId(21L);
        invoice.setOriginalFileName("vendor\\../invoice.pdf");
        invoice.setFilePath("/safe/uploads/uuid.pdf");

        when(invoiceRepository.findById(21L)).thenReturn(Optional.of(invoice));
        when(fileStorageService.resolveMimeType("/safe/uploads/uuid.pdf")).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes("/safe/uploads/uuid.pdf")).thenReturn(VALID_PDF_BYTES);

        InvoiceService.StoredFileContent content = invoiceService.getInvoiceFile(21L);

        assertEquals("application/pdf", content.mimeType());
        assertEquals(VALID_PDF_BYTES.length, content.bytes().length);
        assertFalse(content.safeFileName().contains("/"));
        assertFalse(content.safeFileName().contains("\\"));
    }
}
