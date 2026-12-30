package com.invoiceguard.controller;

import com.invoiceguard.dto.AuditLogResponseDto;
import com.invoiceguard.dto.InvoiceResponseDto;
import com.invoiceguard.dto.InvoiceStatisticsDto;
import com.invoiceguard.dto.ValidationResultDto;
import com.invoiceguard.enums.InvoiceStatus;
import com.invoiceguard.exception.ExtractionException;
import com.invoiceguard.exception.GlobalExceptionHandler;
import com.invoiceguard.exception.InvalidFileException;
import com.invoiceguard.exception.InvalidInvoiceStateException;
import com.invoiceguard.exception.InvoiceNotFoundException;
import com.invoiceguard.exception.InvoiceValidationException;
import com.invoiceguard.service.InvoiceApprovalService;
import com.invoiceguard.service.InvoiceReviewService;
import com.invoiceguard.service.InvoiceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class InvoiceControllerTest {

    private static final byte[] VALID_PDF_BYTES = "%PDF-1.4\n%sample".getBytes(StandardCharsets.US_ASCII);

    @Mock
    private InvoiceService invoiceService;

    @Mock
    private InvoiceReviewService invoiceReviewService;

    @Mock
    private InvoiceApprovalService invoiceApprovalService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        InvoiceController controller = new InvoiceController(
                invoiceService,
                invoiceReviewService,
                invoiceApprovalService
        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    @Test
    void uploadValidPdfReturns202AcceptedAndHidesInternalPath() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "invoice.pdf", "application/pdf", VALID_PDF_BYTES);

        InvoiceResponseDto dto = new InvoiceResponseDto();
        dto.setId(1L);
        dto.setOriginalFileName("invoice.pdf");
        dto.setStatus(InvoiceStatus.PROCESSING);
        dto.setDuplicateDetected(false);
        dto.setMessage("Invoice uploaded. AI extraction started in the background.");

        when(invoiceService.uploadInvoice(any())).thenReturn(dto);

        mockMvc.perform(multipart("/api/invoices/upload").file(file))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.originalFileName").value("invoice.pdf"))
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andExpect(jsonPath("$.duplicateDetected").value(false))
                .andExpect(content().string(not(containsString("filePath"))));
    }

    @Test
    void uploadEmptyFileReturns400() throws Exception {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);
        when(invoiceService.uploadInvoice(any()))
                .thenThrow(new InvalidFileException("Uploaded file must not be empty.", HttpStatus.BAD_REQUEST));

        mockMvc.perform(multipart("/api/invoices/upload").file(empty))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void uploadOversizedFileReturns413() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "huge.pdf", "application/pdf", VALID_PDF_BYTES);
        when(invoiceService.uploadInvoice(any()))
                .thenThrow(new InvalidFileException("File size exceeds the maximum allowed limit of 10 MB.", HttpStatus.CONTENT_TOO_LARGE));

        mockMvc.perform(multipart("/api/invoices/upload").file(file))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.status").value(413));
    }

    @Test
    void uploadUnsupportedFileReturns415() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain", "hi".getBytes(StandardCharsets.UTF_8));
        when(invoiceService.uploadInvoice(any()))
                .thenThrow(new InvalidFileException("Unsupported file type.", HttpStatus.UNSUPPORTED_MEDIA_TYPE));

        mockMvc.perform(multipart("/api/invoices/upload").file(file))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415));
    }

    @Test
    void getMissingInvoiceReturns404() throws Exception {
        when(invoiceService.getInvoiceById(99L)).thenThrow(new InvoiceNotFoundException(99L));

        mockMvc.perform(get("/api/invoices/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Invoice not found with id: 99"));
    }

    @Test
    void getAllInvoicesReturnsPaginated200() throws Exception {
        InvoiceResponseDto dto = new InvoiceResponseDto();
        dto.setId(1L);
        dto.setOriginalFileName("invoice.pdf");
        dto.setStatus(InvoiceStatus.UPLOADED);

        when(invoiceService.getInvoices(any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(dto), PageRequest.of(0, 10), 1));

        mockMvc.perform(get("/api/invoices?page=0&size=10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void getStatisticsReturnsDatabaseCounts() throws Exception {
        InvoiceStatisticsDto stats = new InvoiceStatisticsDto();
        stats.setTotalInvoices(12);
        stats.setNeedsReview(4);
        stats.setApproved(6);
        stats.setDuplicates(1);
        stats.setRejected(1);

        when(invoiceService.getStatistics()).thenReturn(stats);

        mockMvc.perform(get("/api/invoices/statistics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalInvoices").value(12))
                .andExpect(jsonPath("$.needsReview").value(4))
                .andExpect(jsonPath("$.approved").value(6))
                .andExpect(jsonPath("$.duplicates").value(1));
    }

    @Test
    void retryExtractionReturns202AcceptedWhenQueued() throws Exception {
        InvoiceResponseDto dto = new InvoiceResponseDto();
        dto.setId(5L);
        dto.setStatus(InvoiceStatus.PROCESSING);

        when(invoiceService.retryExtraction(5L)).thenReturn(dto);

        mockMvc.perform(post("/api/invoices/5/retry-extraction"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(5))
                .andExpect(jsonPath("$.status").value("PROCESSING"));
    }

    @Test
    void retryExtractionReturns409ForApprovedInvoice() throws Exception {
        when(invoiceService.retryExtraction(6L))
                .thenThrow(new InvalidInvoiceStateException("Cannot retry extraction for an approved invoice."));

        mockMvc.perform(post("/api/invoices/6/retry-extraction"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void retryExtractionReturns429WhenQuotaExceeded() throws Exception {
        when(invoiceService.retryExtraction(7L))
                .thenThrow(new ExtractionException("Gemini API rate limit or quota exceeded.", HttpStatus.TOO_MANY_REQUESTS));

        mockMvc.perform(post("/api/invoices/7/retry-extraction"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void validateInvoiceEndpointReturns200WithSummary() throws Exception {
        ValidationResultDto result = new ValidationResultDto();
        result.setInvoiceId(1L);
        result.setStatus(InvoiceStatus.READY_FOR_APPROVAL);
        result.setReadyForApproval(true);
        result.setErrorCount(0);
        result.setWarningCount(0);

        when(invoiceService.validateInvoice(1L)).thenReturn(result);

        mockMvc.perform(post("/api/invoices/1/validate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceId").value(1))
                .andExpect(jsonPath("$.status").value("READY_FOR_APPROVAL"))
                .andExpect(jsonPath("$.readyForApproval").value(true));
    }

    @Test
    void getValidationResultEndpointReturns200() throws Exception {
        ValidationResultDto result = new ValidationResultDto();
        result.setInvoiceId(2L);
        result.setStatus(InvoiceStatus.NEEDS_REVIEW);
        result.setErrorCount(1);
        result.setReadyForApproval(false);

        when(invoiceService.getValidationResult(2L)).thenReturn(result);

        mockMvc.perform(get("/api/invoices/2/validation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceId").value(2))
                .andExpect(jsonPath("$.errorCount").value(1))
                .andExpect(jsonPath("$.readyForApproval").value(false));
    }

    @Test
    void updateInvoiceReturns200() throws Exception {
        InvoiceResponseDto dto = new InvoiceResponseDto();
        dto.setId(1L);
        dto.setStatus(InvoiceStatus.READY_FOR_APPROVAL);
        dto.setVersion(2L);

        when(invoiceReviewService.updateInvoice(eq(1L), any())).thenReturn(dto);

        mockMvc.perform(put("/api/invoices/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"vendorName\":\"Acme LLC\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("READY_FOR_APPROVAL"));
    }

    @Test
    void approveInvoiceReturns200And422OnValidationFailure() throws Exception {
        InvoiceResponseDto approved = new InvoiceResponseDto();
        approved.setId(1L);
        approved.setStatus(InvoiceStatus.APPROVED);
        when(invoiceApprovalService.approveInvoice(eq(1L), any())).thenReturn(approved);

        mockMvc.perform(post("/api/invoices/1/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        when(invoiceApprovalService.approveInvoice(eq(2L), any()))
                .thenThrow(new InvoiceValidationException("Unresolved validation errors."));

        mockMvc.perform(post("/api/invoices/2/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.status").value(422));
    }

    @Test
    void rejectWithoutReasonReturns400() throws Exception {
        mockMvc.perform(post("/api/invoices/1/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \",\"version\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void getAuditLogsReturns200() throws Exception {
        AuditLogResponseDto entry = new AuditLogResponseDto();
        entry.setId(1L);
        entry.setAction("UPLOADED");
        when(invoiceReviewService.getAuditLogs(1L)).thenReturn(List.of(entry));

        mockMvc.perform(get("/api/invoices/1/audit-logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("UPLOADED"));
    }

    @Test
    void getInvoiceFileReturnsInlinePdfWithoutExposingPaths() throws Exception {
        InvoiceService.StoredFileContent fileContent = new InvoiceService.StoredFileContent(
                VALID_PDF_BYTES,
                "application/pdf",
                "sample-invoice.pdf"
        );
        when(invoiceService.getInvoiceFile(1L)).thenReturn(fileContent);

        mockMvc.perform(get("/api/invoices/1/file"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("sample-invoice.pdf")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }
}
