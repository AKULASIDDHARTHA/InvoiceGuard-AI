package com.invoiceguard.util;

import java.util.Locale;

/**
 * Conservative normalization helpers shared across extraction and duplicate validation.
 *
 * Design rule:
 * - Only trims outer whitespace, normalizes letter casing, and collapses internal whitespace.
 * - Does NOT remove hyphens, slashes, underscores, or leading zeros from invoice numbers
 *   so meaningful vendor identifiers are never collapsed together accidentally.
 */
public final class NormalizationUtil {

    private NormalizationUtil() {
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static String normalizeVendorName(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        return trimmed.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public static String normalizeInvoiceNumber(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        // Preserves leading zeros and meaningful punctuation (e.g., INV-0042, 2026/001)
        return trimmed.toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public static String normalizeCurrency(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }
}
