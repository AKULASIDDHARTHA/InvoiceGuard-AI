package com.invoiceguard.service;

import com.invoiceguard.dto.InvoiceExtractionDto;
import com.invoiceguard.exception.ExtractionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(MockitoExtension.class)
class GeminiServiceTest {

    private static final String BASE_URL = "https://generativelanguage.googleapis.com";
    private static final String MODEL = "gemini-3.8-flash";
    private static final String ENDPOINT = BASE_URL + "/v1beta/models/" + MODEL + ":generateContent";
    private static final String FAKE_PATH = "/safe/uploads/sample.pdf";
    private static final byte[] PDF_BYTES = "%PDF-1.4\nsample".getBytes();

    @Mock
    private FileStorageService fileStorageService;

    private JsonMapper jsonMapper;
    private MockRestServiceServer mockServer;
    private GeminiService geminiService;

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder().build();
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        mockServer = MockRestServiceServer.bindTo(builder).build();
        geminiService = new GeminiService(fileStorageService, jsonMapper, builder.build(), "test-key-placeholder", MODEL);
    }

    @Test
    void extractInvoiceDataParsesValidStructuredResponse() {
        String extractedJson = """
                {
                  "vendorName": "Acme Supplies LLC",
                  "invoiceNumber": "00421",
                  "invoiceDate": "2026-11-15",
                  "dueDate": "2026-12-15",
                  "currency": "USD",
                  "subtotal": 200.00,
                  "taxAmount": 20.00,
                  "discountAmount": 10.00,
                  "totalAmount": 210.00,
                  "lineItems": [
                    {"description": "Paper", "quantity": 2, "unitPrice": 50.00, "totalPrice": 100.00},
                    {"description": "Toner", "quantity": 1, "unitPrice": 100.00, "totalPrice": 100.00}
                  ],
                  "uncertainFields": [],
                  "missingFields": []
                }
                """;
        String envelope = jsonMapper.writeValueAsString(java.util.Map.of(
                "candidates", java.util.List.of(java.util.Map.of(
                        "content", java.util.Map.of(
                                "parts", java.util.List.of(java.util.Map.of("text", extractedJson))
                        )
                ))
        ));

        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key-placeholder"))
                .andRespond(withSuccess(envelope, MediaType.APPLICATION_JSON));

        InvoiceExtractionDto result = geminiService.extractInvoiceData(FAKE_PATH);

        assertEquals("Acme Supplies LLC", result.getVendorName());
        assertEquals("00421", result.getInvoiceNumber());
        assertEquals(LocalDate.of(2026, 11, 15), result.getInvoiceDate());
        assertEquals(new BigDecimal("210.00"), result.getTotalAmount());
        assertEquals(2, result.getLineItems().size());
        mockServer.verify();
    }

    @Test
    void throwsOnMissingApiKey() {
        GeminiService serviceWithoutKey = new GeminiService(
                fileStorageService, jsonMapper, RestClient.builder().baseUrl(BASE_URL).build(), "", MODEL
        );

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> serviceWithoutKey.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("api key"));
    }

    @Test
    void throwsOnInvalidJsonFromModel() {
        String envelope = """
                {
                  "candidates": [{
                    "content": { "parts": [{ "text": "{not valid json" }] }
                  }]
                }
                """;

        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess(envelope, MediaType.APPLICATION_JSON));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("invalid json"));
    }

    @Test
    void throwsOnEmptyAiResponse() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess("{\"candidates\":[]}", MediaType.APPLICATION_JSON));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
    }

    @Test
    void handlesRateLimitError() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
    }

    @Test
    void handlesAuthFailureWithoutExposingSecrets() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
        assertTrue(ex.getMessage().contains("GEMINI_API_KEY"));
        assertTrue(!ex.getMessage().contains("test-key-placeholder"));
    }

    @Test
    void handlesNetworkTimeout() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withException(new java.net.http.HttpTimeoutException("request timed out")));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("timed out"));
        mockServer.verify();
    }

    @Test
    void handlesNetworkConnectErrorWithRetriesWithoutClaimingTimeout() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withException(new java.net.ConnectException("Connection refused")));
        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withException(new java.net.ConnectException("Connection refused")));
        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withException(new java.net.ConnectException("Connection refused")));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("network error"));
        assertTrue(ex.getMessage().contains("3 attempt"));
        mockServer.verify();
    }

    @Test
    void retriesOnHttp503AndSucceedsOnSecondAttempt() {
        String validEnvelope = """
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"vendorName\\":\\"Recovered Corp\\",\\"lineItems\\":[],\\"uncertainFields\\":[],\\"missingFields\\":[]}"
                      }]
                    }
                  }]
                }
                """;
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withSuccess(validEnvelope, MediaType.APPLICATION_JSON));

        InvoiceExtractionDto result = geminiService.extractInvoiceData(FAKE_PATH);
        assertEquals("Recovered Corp", result.getVendorName());
        mockServer.verify();
    }

    @Test
    void stopsAfterThreeAttemptsOnPersistentHttp503() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        mockServer.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        mockServer.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertTrue(ex.getMessage().contains("503"));
        assertTrue(ex.getMessage().contains("3 attempt"));
        mockServer.verify();
    }

    @Test
    void distinguishesQuotaExhaustionFromTemporaryRateLimit() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        String quotaBody = """
                {"error":{"status":"RESOURCE_EXHAUSTED","message":"You exceeded your current quota, please check your plan and billing details."}}
                """;
        mockServer.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(quotaBody));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertTrue(ex.getMessage().toLowerCase().contains("quota exhausted"));
        mockServer.verify();
    }

    @Test
    void parsesNumericRetryAfterHeader() {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.set(org.springframework.http.HttpHeaders.RETRY_AFTER, "5");
        assertEquals(5000L, geminiService.parseRetryAfterMillis(headers));
    }

    @Test
    void doesNotRetryOnBadRequest() {
        when(fileStorageService.resolveMimeType(FAKE_PATH)).thenReturn("application/pdf");
        when(fileStorageService.readFileBytes(FAKE_PATH)).thenReturn(PDF_BYTES);

        mockServer.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.BAD_REQUEST));

        ExtractionException ex = assertThrows(ExtractionException.class,
                () -> geminiService.extractInvoiceData(FAKE_PATH));

        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex.getStatus());
        mockServer.verify();
    }

    @Test
    void defaultResponseTimeoutIs600SecondsAndSupportsResponsesOver120s() {
        assertEquals(600, geminiService.getResponseTimeoutSeconds());
    }

    @Test
    void skipsThoughtPartsWhenParsingGeminiResponse() {
        String envelope = """
                {
                  "candidates": [{
                    "content": {
                      "parts": [
                        { "thought": true, "text": "thinking about invoice..." },
                        { "text": "{\\"vendorName\\":\\"ThoughtTest LLC\\",\\"lineItems\\":[],\\"uncertainFields\\":[],\\"missingFields\\":[]}" }
                      ]
                    }
                  }]
                }
                """;

        InvoiceExtractionDto result = geminiService.parseGeminiResponse(envelope);
        assertEquals("ThoughtTest LLC", result.getVendorName());
    }

    @Test
    void handlesNullAndMissingFieldsInValidJson() {
        String envelope = """
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"vendorName\\":\\"Beta Corp\\",\\"invoiceNumber\\":null,\\"invoiceDate\\":null,\\"lineItems\\":[],\\"uncertainFields\\":[\\"invoiceDate\\"],\\"missingFields\\":[\\"invoiceNumber\\"]}"
                      }]
                    }
                  }]
                }
                """;
        InvoiceExtractionDto result = geminiService.parseGeminiResponse(envelope);

        assertEquals("Beta Corp", result.getVendorName());
        assertNull(result.getInvoiceNumber());
        assertNull(result.getInvoiceDate());
        assertEquals(1, result.getUncertainFields().size());
        assertEquals(1, result.getMissingFields().size());
    }
}
