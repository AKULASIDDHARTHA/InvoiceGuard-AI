# Human Review, Approval & Concurrency Decisions — InvoiceGuard AI

This document summarizes the implementation decisions for invoice editing, warning acknowledgement, approval, rejection, audit history, and original document preview.

## 1. Demo Clerk Identity (Local Development Disclaimer)
- Authentication is **not** yet implemented in InvoiceGuard AI.
- Human actions (`FIELD_UPDATED`, `LINE_ITEM_*`, `WARNING_ACKNOWLEDGED`, `APPROVED`, `REJECTED`) record the configured demo clerk identity from `app.demo-clerk-identity` (default: `demo-clerk`).
- This does **not** represent an authenticated user identity. When Spring Security / OIDC is added later, replace the injected `demoClerkIdentity` with the authenticated principal.

## 2. Human Review & Warning Acknowledgement Rules
- Clerks can edit header fields (`vendorName`, `invoiceNumber`, `invoiceDate`, `dueDate`, `currency`, `subtotal`, `taxAmount`, `discountAmount`, `totalAmount`) and add/update/remove line items via `PUT /api/invoices/{id}` with the current `version`.
- `InvoiceUpdateDto` intentionally excludes `status`, `filePath`, `fileHash`, `approvedAt`, and timestamps so clients cannot mutate system-managed fields.
- Invoices in `APPROVED`, `REJECTED`, or `PROCESSING` status cannot be edited or have warnings acknowledged (`409 Conflict`).
- Clerks may explicitly acknowledge **reviewable warnings** (`WARNING` / `INFO`) via `POST /api/invoices/{id}/issues/{issueId}/acknowledge` with a mandatory non-blank `reason` and current `version`.
- **Non-dismissible issues (HTTP `422`):** Any `ERROR`-severity issue or any issue with code in:
  - `MISSING_VENDOR`, `MISSING_INVOICE_NUMBER`, `MISSING_INVOICE_DATE`, `MISSING_TOTAL`
  - `INVALID_QUANTITY`, `LINE_ITEM_MISMATCH`, `SUBTOTAL_MISMATCH`, `TOTAL_MISMATCH`
  - `CONFIRMED_DUPLICATE`, `EXTRACTION_FAILED`
- When a clerk edits a field:
  - Unresolved AI extraction warnings (`MISSING_FIELD`, `UNCERTAIN_FIELD`) for that field are automatically resolved with reason `"Corrected during human review"`.
  - Previous acknowledgements on related warnings (direct field, line items, calculations, dates, and duplicate warnings) are invalidated so the clerk re-verifies after revalidation.
- `InvoiceValidationService.reconcileIssues(...)` preserves explicit clerk acknowledgements on `WARNING`/`INFO` deterministic issues across revalidation (including the pre-approval revalidation run), while `ERROR` issues always remain unresolved while active.

## 3. Approval & Rejection Rules
- **Approval (`POST /api/invoices/{id}/approve`):**
  - Only records the clerk's approval decision (`status = APPROVED`, `approvedAt = now`). It never initiates or simulates financial payments.
  - Requires current status `READY_FOR_APPROVAL` and matching optimistic lock `version`.
  - Reruns `InvoiceValidationService.validateInvoice(id)` immediately before approving (within the same transaction).
  - Rejects unresolved errors or unacknowledged warnings (`422`), blank normalized identifiers (`422`), stale versions (`409`), or duplicate approved invoices (`409`).
- **Rejection (`POST /api/invoices/{id}/reject`):**
  - Requires a non-blank `reason` (`400` if blank) and matching `version`.
  - Rejects already `APPROVED`, already `REJECTED`, or `PROCESSING` invoices (`409`).
  - Records `"REJECTED: <reason>"` in `audit_logs`.

## 4. Two-Layer Concurrent Duplicate Approval Protection
1. **Application layer:** Spring `@Transactional` + JPA `@Version` optimistic locking on `Invoice` + `existsApprovedDuplicate(...)` pre-check + `saveAndFlush(...)`.
2. **PostgreSQL database layer:** Idempotent migration at `backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql` adds:
   - Check constraint `chk_invoices_approved_identifiers_not_blank`: forbids `APPROVED` rows with `NULL` or blank `normalized_vendor_name` / `normalized_invoice_number`.
   - Partial unique index `uq_invoices_approved_vendor_number` on `(normalized_vendor_name, normalized_invoice_number)` `WHERE status = 'APPROVED'` and both normalized identifiers are non-null/non-blank.
- Because `validateInvoice`, `saveAndFlush(invoice)`, and `saveAndFlush(auditLog)` run inside the same transaction, any `DataIntegrityViolationException` or `ObjectOptimisticLockingFailureException` rolls back the entire transaction cleanly (leaving **no** incorrect `APPROVED` audit record) and returns HTTP **`409 Conflict`**.

### Applying the SQL Migration
Run this non-destructive, idempotent script against your local PostgreSQL database:
```powershell
psql -h localhost -p 5432 -U postgres -d invoiceguard_db -f backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql
```
*(No existing rows are modified or deleted. Note: if duplicate `APPROVED` rows already exist in `invoiceguard_db`, PostgreSQL will reject creating the unique index until those existing rows are manually resolved.)*

## 5. Reproducible Simultaneous Approval Test (PostgreSQL)
1. Ensure the migration above has been applied and the backend is running.
2. Upload/prepare two separate invoices (`id=A` and `id=B`) with **different file hashes** (different PDFs) but the **same** normalized `vendorName` and `invoiceNumber`, both in `READY_FOR_APPROVAL`.
3. In PowerShell, fire both approval requests simultaneously:
   ```powershell
   $j1 = Start-Job { Invoke-WebRequest -Method POST -Uri "http://localhost:8080/api/invoices/A/approve" -ContentType "application/json" -Body '{"version":2}' -SkipHttpErrorCheck | Select-Object StatusCode, Content }
   $j2 = Start-Job { Invoke-WebRequest -Method POST -Uri "http://localhost:8080/api/invoices/B/approve" -ContentType "application/json" -Body '{"version":2}' -SkipHttpErrorCheck | Select-Object StatusCode, Content }
   Receive-Job -Wait -AutoRemoveJob $j1, $j2
   ```
   *(On Windows PowerShell 5.1, omit `-SkipHttpErrorCheck` and wrap `Invoke-WebRequest` in `try { ... } catch { $_.Exception.Response.StatusCode.value__ }`.)*
4. Expected outcome: **exactly one** returns `200 OK` (`APPROVED`), and the other returns `409 Conflict` with no `APPROVED` audit log written for the losing invoice.

## 6. Original Document Preview Security
- `GET /api/invoices/{id}/file` loads files exclusively via `FileStorageService`, which enforces upload-directory boundary checks (preventing directory traversal) and restricts MIME types to `application/pdf`, `image/jpeg`, and `image/png`.
- Responses include `Content-Disposition: inline; filename="..."` (sanitized against header injection) and `X-Content-Type-Options: nosniff`.
- Internal filesystem paths are never exposed.

## 7. Remaining Limitations
- No authentication/RBAC yet (`demo-clerk` identity is used for local development).
- Schema migration is shipped as an idempotent SQL script rather than Flyway/Liquibase auto-execution (no extra dependencies added).
- If a clerk uploads a file whose extracted vendor/number matches a previously approved invoice, `PUT /api/invoices/{id}` recalculates normalized identifiers and revalidates; if the clerk corrects them to a different legitimate invoice number, validation can clear the duplicate flag.
