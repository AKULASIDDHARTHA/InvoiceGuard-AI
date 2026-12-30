# Testing Guide & Verification Report — InvoiceGuard AI

This document records the automated tests that were **actually executed**, what is **not** covered by automated runs yet, and how to reproduce manual/concurrency checks against a local PostgreSQL instance.

## 1. Automated Backend Unit Tests

Executed via Maven Wrapper on **2026-12-30** (`backend/mvnw.cmd -B -o -f backend/pom.xml ... test`):

| Test Suite | Tests Run | Passed | Failed | Errors | Skipped | Focus |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| `HealthControllerTest` | 1 | 1 | 0 | 0 | 0 | `GET /api/health` readiness response |
| `InvoiceControllerTest` | 17 | 17 | 0 | 0 | 0 | MockMvc REST contract for upload (`202`/`201`), retrieval, retry, validation, update, acknowledge, approve, reject, audit logs, inline file preview, error status codes |
| `FileStorageServiceTest` | 7 | 7 | 0 | 0 | 0 | PDF/image magic-byte validation, empty/unsupported/oversized rejection, traversal protection, SHA-256 hashing |
| `GeminiServiceTest` | 16 | 16 | 0 | 0 | 0 | Multimodal request construction, structured JSON parsing, `thought` filtering, timeout handling, HTTP `503`/transient retries, `429` quota vs. rate limit distinction, empty/invalid response handling |
| `InvoiceExtractionServiceTest` | 9 | 9 | 0 | 0 | 0 | Async `PROCESSING` snapshot return, duplicate-job guard, stalled `PROCESSING` recovery, obsolete `EXTRACTION_FAILED` issue resolution on retry, error transitions, skipping duplicate/approved invoices |
| `InvoiceReviewAndApprovalServiceTest` | 12 | 12 | 0 | 0 | 0 | Editing header & line items, audit logging, auto-revalidation, warning acknowledgement rules, approval gating, duplicate/stale-version `409` conflicts, rejection reason enforcement |
| `InvoiceServiceTest` | 9 | 9 | 0 | 0 | 0 | Upload orchestration, SHA-256 duplicate detection, pagination/filtering, statistics, not-found handling |
| `InvoiceValidationServiceTest` | 18 | 18 | 0 | 0 | 0 | Required fields, line-item math, subtotal/grand-total checks, `BigDecimal` rounding tolerance, dates (`Clock`), ISO 4217 currency, duplicate checks A/B/C, idempotent issue reconciliation, preserving AI warnings |
| **Total** | **89** | **89** | **0** | **0** | **0** | **All executed unit tests passed (`BUILD SUCCESS`)** |

> **Test fix applied during verification:** `InvoiceExtractionServiceTest.preventsDuplicateSimultaneousExtractionJobsForSameInvoice` intermittently failed with Mockito `UnnecessaryStubbingException` because `shutdownNow()` interrupted the worker thread before its final stubbed repository calls completed. Updated the test to call `realExecutor.shutdown()` and `awaitTermination(...)` before falling back to `shutdownNow()`.

### Tests Not Executed
- **`BackendApplicationTests`**: Loads the full Spring Boot application context against live PostgreSQL (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`) and requires `GEMINI_API_KEY`. It was intentionally excluded from offline unit runs so existing local database records are never touched.
- **No automated database integration test (Testcontainers / PostgreSQL):** Repository JPQL queries and the partial unique index are verified manually against local PostgreSQL.

### Command to Run Backend Unit Tests
PowerShell (from repo root):
```powershell
.\backend\mvnw.cmd -B -f .\backend\pom.xml "-Dtest=HealthControllerTest,FileStorageServiceTest,InvoiceServiceTest,InvoiceControllerTest,GeminiServiceTest,InvoiceExtractionServiceTest,InvoiceValidationServiceTest,InvoiceReviewAndApprovalServiceTest" test
```
Bash / macOS / Linux:
```bash
./backend/mvnw -B -f ./backend/pom.xml "-Dtest=HealthControllerTest,FileStorageServiceTest,InvoiceServiceTest,InvoiceControllerTest,GeminiServiceTest,InvoiceExtractionServiceTest,InvoiceValidationServiceTest,InvoiceReviewAndApprovalServiceTest" test
```

## 2. Frontend Verification

Executed on **2026-12-30**:

| Check | Command | Result |
| --- | --- | --- |
| Production build | `npm run build` (in `frontend/`) | **Passed** — `1689 modules transformed`, `dist/` generated in `12.63s` |

> **Important limitation:** `frontend/package.json` does **not** include an automated unit, component, or E2E test runner (no Vitest/Jest/Playwright scripts yet). Frontend behavior is verified via Vite production compilation and manual browser testing against the running backend.

## 3. Manual End-to-End Verification Checklist
1. **Health check:** `GET http://localhost:8080/api/health` returns `200 OK` with `{ "status": "UP", ... }`.
2. **Upload & async extraction:** Upload a synthetic PDF/PNG via `/upload`. Confirm `202 Accepted` returns immediately with `PROCESSING`, the UI polls `GET /api/invoices/{id}` every 5 seconds with an elapsed timer, and stale `EXTRACTION_FAILED` messages stay hidden while `PROCESSING`.
3. **File-hash duplicate:** Re-upload the identical file. Confirm `201 Created` with status `DUPLICATE`, linked `duplicateOfInvoiceId`, and Gemini is skipped.
4. **Validation & review:** On `/invoices/:id`, confirm original PDF/image renders inline (`GET /api/invoices/{id}/file`), edit fields/line items, click **Save Corrections**, verify field diffs appear in the **Audit History** drawer, and verify server-side revalidation runs.
5. **Warning acknowledgement:** Acknowledge a reviewable `WARNING` with a reason; confirm `ERROR` and non-dismissible codes (`TOTAL_MISMATCH`, `CONFIRMED_DUPLICATE`, etc.) cannot be dismissed.
6. **Manual entry fallback:** On an `EXTRACTION_FAILED` invoice, enter fields manually, save corrections, verify status transitions to `NEEDS_REVIEW` / `READY_FOR_APPROVAL`, and audit history logs `MANUAL_ENTRY_SAVED`.
7. **Rejection:** Reject a non-approved invoice without a reason (expect `400`), then with a reason (expect `200`, `REJECTED`, read-only UI).
8. **Approval:** Approve a `READY_FOR_APPROVAL` invoice with matching `version` (expect `200`, `APPROVED`, `approvedAt` set, read-only UI).
9. **Simultaneous duplicate approval (PostgreSQL):** Follow the reproducible PowerShell test in [REVIEW_APPROVAL_DECISIONS.md](REVIEW_APPROVAL_DECISIONS.md#5-reproducible-simultaneous-approval-test-postgresql) after applying `backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql`. Confirm exactly one request returns `200 OK` and the other returns `409 Conflict` with no stray `APPROVED` audit record.

## 4. Known Runtime Note
During earlier local manual testing, an already-running backend process on port `8080` needed to be restarted after code updates (timeout/retry/async changes) before `retry-extraction` reflected the updated `GeminiService` behavior. Always restart the Spring Boot server after pulling backend changes.
