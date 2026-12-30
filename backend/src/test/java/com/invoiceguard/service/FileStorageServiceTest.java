package com.invoiceguard.service;

import com.invoiceguard.exception.InvalidFileException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileStorageServiceTest {

    // Minimal valid magic-byte headers for each allowed format
    private static final byte[] VALID_PDF_BYTES = "%PDF-1.4\n%sample invoice".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VALID_PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01
    };
    private static final byte[] VALID_JPEG_BYTES = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10
    };

    @TempDir
    Path tempUploadDir;

    private FileStorageService fileStorageService;

    @BeforeEach
    void setUp() {
        fileStorageService = new FileStorageService(tempUploadDir.toString());
    }

    @Test
    void validateAndStoreValidPdf() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "invoice-001.pdf",
                "application/octet-stream", // intentionally not trusting client MIME type
                VALID_PDF_BYTES
        );

        FileStorageService.ValidatedFile validated = fileStorageService.validateFile(file);
        String hash = fileStorageService.calculateSha256(file);
        String storedPath = fileStorageService.storeFile(file, validated.extension());

        assertEquals("invoice-001.pdf", validated.originalFileName());
        assertEquals("pdf", validated.extension());
        assertEquals(64, hash.length());
        assertTrue(Files.exists(Path.of(storedPath)));
        assertTrue(Path.of(storedPath).startsWith(tempUploadDir.toAbsolutePath().normalize()));
        assertFalse(Path.of(storedPath).getFileName().toString().equals("invoice-001.pdf"));
    }

    @Test
    void validateValidPngAndJpegImages() {
        MockMultipartFile pngFile = new MockMultipartFile("file", "receipt.png", "application/octet-stream", VALID_PNG_BYTES);
        MockMultipartFile jpgFile = new MockMultipartFile("file", "scan.JPG", "application/octet-stream", VALID_JPEG_BYTES);

        assertEquals("png", fileStorageService.validateFile(pngFile).extension());
        assertEquals("jpg", fileStorageService.validateFile(jpgFile).extension());
    }

    @Test
    void rejectEmptyFile() {
        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> fileStorageService.validateFile(emptyFile));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void rejectUnsupportedFileExtension() {
        MockMultipartFile txtFile = new MockMultipartFile(
                "file",
                "notes.txt",
                "text/plain",
                "not an invoice".getBytes(StandardCharsets.UTF_8)
        );

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> fileStorageService.validateFile(txtFile));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ex.getStatus());
    }

    @Test
    void rejectSpoofedContentWithPdfExtension() {
        MockMultipartFile fakePdf = new MockMultipartFile(
                "file",
                "fake.pdf",
                "application/pdf",
                "plain text disguised as pdf".getBytes(StandardCharsets.UTF_8)
        );

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> fileStorageService.validateFile(fakePdf));

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ex.getStatus());
    }

    @Test
    void rejectOversizedFile() {
        byte[] oversized = new byte[(int) FileStorageService.MAX_FILE_SIZE_BYTES + 1];
        System.arraycopy(VALID_PDF_BYTES, 0, oversized, 0, VALID_PDF_BYTES.length);
        MockMultipartFile bigFile = new MockMultipartFile("file", "large.pdf", "application/pdf", oversized);

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> fileStorageService.validateFile(bigFile));

        assertEquals(HttpStatus.CONTENT_TOO_LARGE, ex.getStatus());
    }

    @Test
    void rejectDirectoryTraversalFilename() {
        MockMultipartFile traversalFile = new MockMultipartFile(
                "file",
                "../evil.pdf",
                "application/pdf",
                VALID_PDF_BYTES
        );

        InvalidFileException ex = assertThrows(InvalidFileException.class,
                () -> fileStorageService.validateFile(traversalFile));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }
}
