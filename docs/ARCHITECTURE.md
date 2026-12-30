# System Architecture — InvoiceGuard AI

This document describes the architecture, data model, asynchronous extraction workflow, transaction boundaries, security controls, and deployment topology of InvoiceGuard AI.

## 1. High-Level Architecture

```mermaid
flowchart LR
    User["Accounts Clerk\n(Browser)"]
    FE["React 19 + Vite\nTailwind CSS v4"]
    BE["Spring Boot 4.2.1\nREST API (Java 17)"]
    DB[("PostgreSQL\ninvoiceguard_db")]
    FS[("File Storage\nuploads/ (UUID files)")]
    Exec["Bounded Executor\ninvoiceExtractionExecutor"]
    Gemini["Google Gemini API\ngemini-3.8-flash"]

    User -->|HTTP| FE
    FE -->|"REST /api/* (Axios)"| BE
    BE -->|JPA / Hibernate| DB
    BE -->|Read / Write / SHA-256| FS
    BE -->|"Submit async job (202)"| Exec
    Exec -->|HTTPS + x-goog-api-key| Gemini
    Exec -->|Save + Validate + Audit| DB
```

- **Frontend (`frontend/`):** Single-page React application built with Vite 6, Tailwind CSS v4, React Router 7, Axios, Lucide React, and Sonner. Communicates exclusively with the Spring Boot backend via `VITE_API_BASE_URL`.
- **Backend (`backend/`):** Layered Spring Boot 4.2.1 application (`controller` → `service` → `repository` → `entity`), strict DTO boundary (no JPA entities returned directly), constructor-based DI, and injectable `java.time.Clock`.
- **Database (`PostgreSQL`):** Authoritative store for invoices, line items, validation issues, and append-only audit logs. Uses `spring.jpa.open-in-view=false`.
- **Document Storage:** Validated PDF/JPG/JPEG/PNG files stored outside static web resources under `UPLOAD_DIR` using UUID filenames.

## 2. Database Schema

```mermaid
erDiagram
    INVOICES ||--o{ INVOICE_ITEMS : contains
    INVOICES ||--o{ VALIDATION_ISSUES : has
    INVOICES ||--o{ AUDIT_LOGS : records

    INVOICES {
        bigint id PK
        varchar vendor_name
        varchar normalized_vendor_name
        varchar invoice_number
        varchar normalized_invoice_number
        date invoice_date
        date due_date
        varchar currency
        numeric subtotal
        numeric tax_amount
        numeric discount_amount
        numeric total_amount
        varchar original_file_name
        varchar file_hash
        varchar file_path
        varchar status
        timestamp created_at
        timestamp updated_at
        timestamp approved_at
        bigint version
    }

    INVOICE_ITEMS {
        bigint id PK
        bigint invoice_id FK
        varchar description
        numeric quantity
        numeric unit_price
        numeric total_price
    }

    VALIDATION_ISSUES {
        bigint id PK
        bigint invoice_id FK
        varchar field_name
        varchar issue_code
        text message
        varchar severity
        boolean resolved
        varchar acknowledged_by
        text acknowledgement_reason
        timestamp acknowledged_at
        timestamp created_at
    }

    AUDIT_LOGS {
        bigint id PK
        bigint invoice_id FK
        varchar action
        varchar field_name
        text old_value
        text new_value
        varchar performed_by
        timestamp created_at
    }
```

### Key Schema Safeguards
- **Optimistic locking:** `@Version` column `version` on `invoices` prevents silent lost updates between concurrent clerks.
- **No cascade delete on `audit_logs`:** Audit records are preserved independently of invoice cleanup.
- **Non-unique `invoice_number` and `file_hash`:** Multiple vendors may share invoice numbers, and duplicate uploads must be persisted for human review and audit visibility.
- **Partial unique index (`V1__approved_invoice_unique_index.sql`):**
  - `chk_invoices_approved_identifiers_not_blank` blocks approving rows with missing/blank normalized vendor name or invoice number.
  - `uq_invoices_approved_vendor_number` enforces uniqueness on `(normalized_vendor_name, normalized_invoice_number)` `WHERE status = 'APPROVED'`.

## 3. Asynchronous Extraction & Transaction Boundaries

```mermaid
sequenceDiagram
    participant UI as React Frontend
    participant API as InvoiceController
    participant Svc as InvoiceService
    participant Ext as InvoiceExtractionService
    participant Pool as invoiceExtractionExecutor
    participant AI as GeminiService
    participant Val as InvoiceValidationService
    participant DB as PostgreSQL

    UI->>API: POST /api/invoices/upload (multipart)
    API->>Svc: uploadInvoice(file)
    Svc->>Svc: Validate magic bytes + size + SHA-256
    Svc->>DB: Check existing file_hash
    alt Duplicate file hash
        Svc->>DB: Save Invoice (DUPLICATE) + AuditLog
        Svc-->>UI: 201 Created (DUPLICATE)
    else New file
        Svc->>DB: Save Invoice (UPLOADED) + AuditLog
        Svc->>Ext: startExtractionAsync(invoiceId)
        Ext->>DB: Update status = PROCESSING + AuditLog (TX committed)
        Ext->>Pool: Submit background job (with duplicate-job guard)
        Ext-->>UI: 202 Accepted (PROCESSING snapshot)
        loop Every 5 seconds
            UI->>API: GET /api/invoices/{id}
            API-->>UI: Current status + data
        end
        Pool->>AI: Call Gemini REST API (outside DB TX)
        AI-->>Pool: Structured JSON (InvoiceExtractionDto)
        Pool->>DB: Save extracted fields, line items, issues (new TX)
        Pool->>Val: validateInvoice(id)
        Val->>DB: Reconcile issues, set NEEDS_REVIEW / READY_FOR_APPROVAL / DUPLICATE
    end
```

- **No open DB transactions during AI calls:** Gemini network I/O (up to `GEMINI_TIMEOUT_SECONDS`, default `600s`) executes outside any Hibernate/JDBC transaction.
- **Bounded concurrency:** `ExtractionAsyncConfig` configures `ThreadPoolExecutor` (`core=2`, `max=4`, `queue=50`, `AbortPolicy`, daemon threads, graceful `shutdown`).
- **Duplicate job guard:** An in-memory `Set<Long>` (`ConcurrentHashMap.newKeySet()`) prevents launching simultaneous extraction jobs for the same invoice ID.
- **Stalled job recovery:** Invoices stuck in `PROCESSING` longer than `GEMINI_STALLED_JOB_MINUTES` (default `12`) become eligible for manual retry via `POST /api/invoices/{id}/retry-extraction`.
- **Clean retry transitions:** On successful extraction, obsolete `EXTRACTION_FAILED` issues are marked `resolved = true` (preserving history without deleting rows), and line items are replaced atomically to prevent duplicates.

## 4. Approval & Concurrency Architecture
1. Pre-check invoice status is `READY_FOR_APPROVAL` and client `version` matches current `@Version`.
2. Re-run `InvoiceValidationService.validateInvoice(id)` inside the same `@Transactional` boundary.
3. Verify no unresolved `ERROR` issues, no unacknowledged `WARNING` issues, and non-blank normalized identifiers.
4. Run `existsApprovedDuplicate(...)` and call `saveAndFlush(invoice)` + `saveAndFlush(auditLog)`.
5. Any `ObjectOptimisticLockingFailureException` or `DataIntegrityViolationException` (from the PostgreSQL partial unique index) rolls back the entire transaction cleanly (no stray `APPROVED` audit record) and returns HTTP `409 Conflict`.

## 5. Security Controls
- **File upload validation:** Extension allowlist + magic-byte content inspection (`%PDF-`, JPEG `FF D8 FF`, PNG `89 50 4E 47`) + 10 MB limit + UUID storage names + canonical path traversal check.
- **Document preview hardening:** `GET /api/invoices/{id}/file` validates MIME type, sanitizes `Content-Disposition: inline`, and sets `X-Content-Type-Options: nosniff`. Internal storage paths are never exposed in JSON responses.
- **CORS:** Restricted to explicit comma-separated origins from `ALLOWED_ORIGINS` (`WebCorsConfig`), with no wildcards.
- **Secrets management:** All credentials (`DB_PASSWORD`, `GEMINI_API_KEY`) are injected via environment variables; Gemini key is sent only in the `x-goog-api-key` header; error handlers and logs never emit secrets or stack traces.
- **Prompt-injection defense:** System instructions are isolated in `systemInstruction` and explicitly treat invoice contents as untrusted data.

## 6. Deployment Architecture Notes
- **Stateless backend, stateful storage:** The backend itself is stateless except for (a) the in-memory extraction job guard (single-instance safe; multi-instance deployments would need a distributed lock/queue) and (b) `UPLOAD_DIR` local disk storage.
- **Persistent document storage:** Cloud PaaS hosts with ephemeral filesystems (e.g., Render/Railway free instances) will wipe local `uploads/` on redeploy. Mount a **persistent volume** at `UPLOAD_DIR` or migrate `FileStorageService` to S3/GCS/Azure Blob storage before production use.
- **Database schema strategy:** Run `backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql` against the managed PostgreSQL instance and consider switching `JPA_DDL_AUTO` from `update` to `validate` (with managed migrations such as Flyway) for production.
- **Health probe:** Configure load balancers/orchestrators to poll `GET /api/health`.
