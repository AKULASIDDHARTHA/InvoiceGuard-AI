# Financial Validation Assumptions — InvoiceGuard AI

This document records the explicit assumptions and design choices behind the deterministic invoice validation engine in `InvoiceValidationService`.

## 1. Tax-Exclusive Standard Calculation
- For standard tax-exclusive invoices, the expected grand total is calculated as:
  ```text
  expectedTotal = subtotal + taxAmount - discountAmount
  ```
- Unknown or missing `taxAmount` or `discountAmount` values are **never** silently assumed to be `0`.
  - If either value is `null`, the validator records an `UNVERIFIABLE_CALCULATION` `WARNING` and skips automatic grand total equality comparison so a human clerk can confirm whether tax/discount is absent or unextracted.
- Invoices with `totalAmount` equal to `subtotal` (or `subtotal - discountAmount`) while `taxAmount > 0` are flagged with `UNVERIFIABLE_CALCULATION` (`WARNING`) as potential **tax-inclusive pricing** rather than blindly rejected as a math error.
- Negative `subtotal` or negative `totalAmount` values are flagged with `UNVERIFIABLE_CALCULATION` (`WARNING`) as potential **credit notes / refunds** requiring manual review.
- Line items with negative `unitPrice` or `totalPrice` generate `NEGATIVE_AMOUNT` (`WARNING`) to surface unexpected deductions or discount rows.

## 2. Precision and Rounding Tolerance
- All monetary arithmetic uses `java.math.BigDecimal` with `RoundingMode.HALF_UP`. `float` and `double` are never used.
- When a valid ISO 4217 currency code is present, decimal scale is resolved from `java.util.Currency#getDefaultFractionDigits()` (e.g., `2` for `USD`, `EUR`, `INR`, `GBP`; `0` for `JPY`, `KRW`; `3` for `BHD`, `KWD`).
- If currency is missing or unrecognized, scale defaults to `2`.
- Rounding tolerance is configurable via `app.validation.rounding-tolerance` (default: `0.01`).
  - Differences less than or equal to the tolerance are accepted; differences strictly greater than the tolerance produce an `ERROR` (`LINE_ITEM_MISMATCH`, `SUBTOTAL_MISMATCH`, or `TOTAL_MISMATCH`).
  - For 0-decimal currencies (e.g., `JPY`), the configured tolerance is preserved unless a smaller fractional difference makes no sense; review `app.validation.rounding-tolerance` when processing predominantly 0- or 3-decimal currencies.

## 3. Currency Handling
- Only valid 3-letter ISO 4217 currency codes recognized by `java.util.Currency` are accepted without warning.
- Ambiguous symbols such as `$`, `€`, `£`, `₹`, or `¥` are **not** guessed into ISO codes and generate `AMBIGUOUS_CURRENCY` (`WARNING`).
- Unrecognized codes generate `UNSUPPORTED_CURRENCY` (`WARNING`).
- Missing currency generates `MISSING_CURRENCY` (`WARNING`) and requires review.

## 4. Dates and Clock
- Date checks use `java.time.LocalDate` and an injectable `java.time.Clock` bean (`TimeConfig`) so tests can freeze the current date.
- A missing `invoiceDate` generates `MISSING_INVOICE_DATE` (`ERROR`) unless AI extraction already flagged it as uncertain, in which case `AMBIGUOUS_DATE` (`WARNING`) is emitted so the clerk verifies the ambiguous date.
- `dueDate` before `invoiceDate`, missing `dueDate`, and `invoiceDate` in the future generate `WARNING` issues (`INVALID_DUE_DATE`, `MISSING_DUE_DATE`, `FUTURE_INVOICE_DATE`).

## 5. Normalization and Duplicate Detection
- File-hash (`SHA-256`) duplicate detection during upload remains unchanged.
- Conservative normalization (`NormalizationUtil`):
  - **Vendor name:** trimmed, lowercased, consecutive internal whitespace collapsed to a single space.
  - **Invoice number:** trimmed, uppercased, consecutive internal whitespace collapsed to a single space. Hyphens, slashes, underscores, punctuation, and **leading zeros are preserved**.
- Business-level duplicate checks exclude the current invoice ID and skip missing/blank identifiers:
  1. **Confirmed duplicate (`CONFIRMED_DUPLICATE`, `ERROR`):** same normalized vendor name and invoice number as an existing `APPROVED` invoice → sets status to `DUPLICATE`.
  2. **Pending duplicate (`DUPLICATE_REVIEW_WARNING`, `WARNING`):** same normalized vendor name and invoice number as another non-approved, non-rejected invoice.
  3. **Possible duplicate (`POSSIBLE_DUPLICATE`, `WARNING`):** same normalized vendor name, `totalAmount`, currency (case-insensitive), and `invoiceDate` as another non-rejected invoice with a different invoice number.
- Preliminary duplicate queries do not replace database-level enforcement; an idempotent PostgreSQL partial unique index migration (`backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql`) enforces uniqueness on approved `(normalized_vendor_name, normalized_invoice_number)` combinations and non-blank identifiers. See [REVIEW_APPROVAL_DECISIONS.md](REVIEW_APPROVAL_DECISIONS.md) for review, approval, and concurrency details.

## 6. Issue Lifecycle and Status Rules
- Extracted financial values are never silently modified.
- Repeated validation updates existing deterministic issues in place (keyed by `issueCode` + `fieldName`) instead of creating duplicates.
- Outdated deterministic issues are marked `resolved = true` when the underlying invoice data is corrected.
- Unresolved AI extraction warnings (e.g., `UNCERTAIN_FIELD`, `MISSING_FIELD`) are preserved untouched.
- Status transitions:
  - Confirmed duplicate → `DUPLICATE`.
  - Any unresolved `ERROR` or `WARNING` → `NEEDS_REVIEW`.
  - No unresolved errors or warnings → `READY_FOR_APPROVAL`.
  - Ordinary validation never automatically sets `APPROVED` and never overwrites `APPROVED`, `REJECTED`, `EXTRACTION_FAILED`, or `PROCESSING`.
