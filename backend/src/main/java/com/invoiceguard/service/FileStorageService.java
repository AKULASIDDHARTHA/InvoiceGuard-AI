package com.invoiceguard.service;

import com.invoiceguard.exception.InvalidFileException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Handles validation, SHA-256 hashing, local storage, and cleanup for uploaded invoice files.
 * Files are stored outside publicly served static resources using UUID-based filenames.
 */
@Service
public class FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(FileStorageService.class);

    public static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024; // 10 MB
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "jpg", "jpeg", "png");

    // Magic-byte signatures used to verify actual file content (never trust MIME type alone)
    private static final byte[] PDF_SIGNATURE = new byte[]{0x25, 0x50, 0x44, 0x46, 0x2D}; // %PDF-
    private static final byte[] JPEG_SIGNATURE = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_SIGNATURE = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private final Path uploadDirectory;

    public FileStorageService(@Value("${app.upload-dir:uploads}") String uploadDir) {
        this.uploadDirectory = Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    /**
     * Holds validated filename metadata before storing the file on disk.
     */
    public record ValidatedFile(String originalFileName, String extension) {
    }

    /**
     * Validates that the uploaded file is non-empty, within size limits, safe from
     * directory traversal, has an allowed extension, and matches expected magic bytes.
     */
    public ValidatedFile validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidFileException("Uploaded file must not be empty.", HttpStatus.BAD_REQUEST);
        }

        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new InvalidFileException(
                    "File size exceeds the maximum allowed limit of 10 MB.",
                    HttpStatus.CONTENT_TOO_LARGE
            );
        }

        String originalFileName = file.getOriginalFilename();
        if (originalFileName == null || originalFileName.isBlank()) {
            throw new InvalidFileException("File name must not be empty.", HttpStatus.BAD_REQUEST);
        }

        String cleanedFileName = originalFileName.trim();
        // Reject path separators, parent-directory references, and null bytes
        if (cleanedFileName.contains("..")
                || cleanedFileName.contains("/")
                || cleanedFileName.contains("\\")
                || cleanedFileName.indexOf('\0') >= 0) {
            throw new InvalidFileException("Invalid file name.", HttpStatus.BAD_REQUEST);
        }

        String extension = extractExtension(cleanedFileName);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new InvalidFileException(
                    "Unsupported file type. Only PDF, JPG, JPEG, and PNG files are allowed.",
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE
            );
        }

        verifyFileContentMatchesExtension(file, extension);

        return new ValidatedFile(cleanedFileName, extension);
    }

    /**
     * Computes a lowercase hexadecimal SHA-256 hash of the uploaded file contents.
     */
    public String calculateSha256(MultipartFile file) {
        try (InputStream inputStream = file.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = inputStream.read(buffer)) != -1) {
                digest.update(buffer, 0, bytesRead);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException | IOException ex) {
            throw new IllegalStateException("Failed to calculate file hash.", ex);
        }
    }

    /**
     * Stores the file in the configured uploads directory using a UUID-based filename.
     * Creates the uploads directory automatically if it does not already exist.
     */
    public String storeFile(MultipartFile file, String extension) {
        try {
            Files.createDirectories(uploadDirectory);

            String storedFileName = UUID.randomUUID() + "." + extension;
            Path targetPath = uploadDirectory.resolve(storedFileName).normalize();

            // Defense in depth: guarantee the resolved path stays inside uploadDirectory
            if (!targetPath.startsWith(uploadDirectory)) {
                throw new InvalidFileException("Invalid storage path.", HttpStatus.BAD_REQUEST);
            }

            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }

            return targetPath.toString();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to store uploaded file.", ex);
        }
    }

    /**
     * Reads raw bytes of a previously stored file after verifying it stays inside
     * the configured uploads directory.
     */
    public byte[] readFileBytes(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            throw new InvalidFileException("Stored invoice file path is missing.", HttpStatus.INTERNAL_SERVER_ERROR);
        }
        try {
            Path path = Paths.get(filePath).toAbsolutePath().normalize();
            if (!path.startsWith(uploadDirectory)) {
                throw new InvalidFileException("Invalid stored file location.", HttpStatus.BAD_REQUEST);
            }
            if (!Files.exists(path) || !Files.isRegularFile(path)) {
                throw new InvalidFileException("Stored invoice file could not be found.", HttpStatus.NOT_FOUND);
            }
            return Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read stored invoice file.", ex);
        }
    }

    /**
     * Resolves the MIME type strictly from the stored file extension (not client headers).
     */
    public String resolveMimeType(String filePath) {
        String extension = extractExtension(filePath == null ? "" : filePath);
        return switch (extension) {
            case "pdf" -> "application/pdf";
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            default -> throw new InvalidFileException(
                    "Unsupported file type. Only PDF, JPG, JPEG, and PNG files are allowed.",
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE
            );
        };
    }

    /**
     * Safely deletes a stored file if database persistence fails.
     * Errors are logged instead of thrown so the original exception is preserved.
     */
    public void deleteFileSilently(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return;
        }
        try {
            Path path = Paths.get(filePath).toAbsolutePath().normalize();
            if (path.startsWith(uploadDirectory)) {
                Files.deleteIfExists(path);
            } else {
                log.warn("Skipped cleanup for path outside upload directory.");
            }
        } catch (IOException ex) {
            log.warn("Failed to clean up stored file after persistence error.", ex);
        }
    }

    private String extractExtension(String fileName) {
        int lastDotIndex = fileName.lastIndexOf('.');
        if (lastDotIndex <= 0 || lastDotIndex == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(lastDotIndex + 1).toLowerCase(Locale.ROOT);
    }

    private void verifyFileContentMatchesExtension(MultipartFile file, String extension) {
        byte[] header = new byte[8];
        int bytesRead;
        try (InputStream inputStream = file.getInputStream()) {
            bytesRead = inputStream.read(header);
        } catch (IOException ex) {
            throw new InvalidFileException("Unable to read uploaded file content.", HttpStatus.BAD_REQUEST);
        }

        boolean matches = switch (extension) {
            case "pdf" -> startsWith(header, bytesRead, PDF_SIGNATURE);
            case "jpg", "jpeg" -> startsWith(header, bytesRead, JPEG_SIGNATURE);
            case "png" -> startsWith(header, bytesRead, PNG_SIGNATURE);
            default -> false;
        };

        if (!matches) {
            throw new InvalidFileException(
                    "File content does not match the declared file type. Only valid PDF, JPG, JPEG, and PNG files are allowed.",
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE
            );
        }
    }

    private boolean startsWith(byte[] data, int length, byte[] signature) {
        if (length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if (data[i] != signature[i]) {
                return false;
            }
        }
        return true;
    }
}
