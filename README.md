# InvoiceGuard AI

AI-powered invoice extraction, deterministic financial validation, duplicate detection, and human-in-the-loop approval workbench built for a city council's accounts payable team.

> **Demo Disclaimer:** This application is a technical demonstration. Uploaded documents are sent to the external **Google Gemini API** for extraction — use **synthetic invoices only**. Approval records a clerk's decision only and does **not** initiate or simulate financial payments.

---

## Problem Statement

Municipal accounts teams receive supplier invoices in mixed PDF and scanned image formats. Manual data entry is slow and error-prone, while blindly trusting OCR/AI outputs risks overpayments, arithmetic errors, and duplicate approvals. InvoiceGuard AI combines fast multimodal AI extraction with independent deterministic `BigDecimal` verification, multi-layer duplicate prevention, side-by-side human review, and an immutable audit trail.

## Key Features

- **Secure Invoice Upload:** Accepts PDF, JPG, JPEG, and PNG files (up to 10 MB) with magic-byte validation, UUID filenames, directory traversal protection, and storage outside static web roots.
- **Asynchronous AI Extraction:** Uploads return `HTTP 202 Accepted` immediately while a bounded background worker (`invoiceExtractionExecutor`) calls the **Google Gemini API** (`gemini-3.8-flash`) with structured JSON output, prompt-injection isolation (`systemInstruction`), configurable 600s timeout, controlled retries with exponential backoff + jitter on `503`/network errors, and stalled-job recovery.
- **Deterministic Validation Engine:** Independently verifies required fields, line-item math (`quantity × unitPrice = totalPrice`), subtotal, tax-exclusive grand total, dates (using injectable `Clock`), and ISO 4217 currencies using `BigDecimal` — never `float` or `double`.
- **Multi-Layer Duplicate Detection:**
  - **Upload level:** SHA-256 hash detection skips AI extraction and marks exact re-uploads as `DUPLICATE`.
  - **Business level:** Checks normalized vendor name + invoice number against approved (`CONFIRMED_DUPLICATE`) and pending (`DUPLICATE_REVIEW_WARNING`) invoices, plus `(vendor, totalAmount, currency, invoiceDate)` heuristics (`POSSIBLE_DUPLICATE`).
  - **Database level:** PostgreSQL partial unique index prevents concurrent duplicate approvals even under race conditions.
- **Side-by-Side Human Review UI:** Sticky PDF/image document viewer (zoom, fit-to-width, download, open in tab) paired with validated editable header fields, editable line-item table, financial summary card, warning acknowledgement modals, and manual entry fallback when extraction fails.
- **Safe Approval, Rejection & Audit Trail:** Requires `READY_FOR_APPROVAL` status, matching optimistic lock `@Version`, in-transaction revalidation, and non-blank rejection reasons. Records every event chronologically in `audit_logs` (no cascade delete).
- **Dashboard & History:** Live database-wide counts (`GET /api/invoices/statistics`), backend search, status filtering, and pagination.

## Technology Stack

| Layer | Technologies |
| --- | --- |
| **Backend** | Java 17 target, Spring Boot `4.2.1`, Maven Wrapper, Spring Web (`RestClient`), Spring Data JPA / Hibernate, Jakarta Validation |
| **Database** | PostgreSQL (`invoiceguard_db`) with idempotent SQL partial unique index migration |
| **AI Extraction** | Google Gemini REST API (`gemini-3.8-flash` default, structured JSON schema, free-tier compatible) |
| **Frontend** | React `19`, Vite `6.4.6`, Tailwind CSS `v4` (`@tailwindcss/vite`), React Router `7`, Axios, Lucide React, Sonner |

## System Architecture

```mermaid
flowchart LR
    Clerk["Accounts Clerk"] --> UI["React 19 + Vite\n(Tailwind CSS v4)"]
    UI -->|"/api/* (Axios)"| API["Spring Boot 4.2.1\nREST API"]
    API --> DB[("PostgreSQL\ninvoiceguard_db")]
    API --> FS[("Document Storage\nUPLOAD_DIR")]
    API --> Worker["Bounded Executor\ninvoiceExtractionExecutor"]
    Worker -->|"HTTPS + x-goog-api-key"| Gemini["Google Gemini API\ngemini-3.8-flash"]
    Worker --> DB
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the ER diagram, async extraction sequence diagram, transaction boundaries, and security controls.

## Project Structure

```text
InvoiceGuard-AI/
├── backend/
│   ├── mvnw, mvnw.cmd, .mvn/wrapper/
│   ├── pom.xml
│   ├── .env.example
│   └── src/
│       ├── main/java/com/invoiceguard/
│       │   ├── config/       # TimeConfig, WebCorsConfig, ExtractionAsyncConfig
│       │   ├── controller/   # InvoiceController, HealthController
│       │   ├── dto/          # Request/response DTOs
│       │   ├── entity/       # Invoice, InvoiceItem, ValidationIssue, AuditLog
│       │   ├── enums/        # InvoiceStatus, ValidationSeverity
│       │   ├── exception/    # GlobalExceptionHandler & custom exceptions
│       │   ├── repository/   # Spring Data JPA repositories
│       │   ├── service/      # Storage, Gemini, Extraction, Validation, Review, Approval
│       │   └── util/         # NormalizationUtil
│       ├── main/resources/
│       │   ├── application.properties
│       │   └── db/migration/V1__approved_invoice_unique_index.sql
│       └── test/java/com/invoiceguard/
├── frontend/
│   ├── .env.example
│   ├── package.json
│   └── src/
│       ├── components/       # layout/, common/, invoice/
│       ├── hooks/            # useDebouncedValue
│       ├── pages/            # Dashboard, Upload, Invoices, InvoiceDetail
│       ├── services/         # api.js, invoiceService.js
│       └── utils/            # decimalHelpers, formatters, statusConfig
└── docs/
    ├── ARCHITECTURE.md
    ├── ASSUMPTIONS.md
    ├── AI_USAGE.md
    ├── CUSTOMER_QUESTIONS.md
    ├── REVIEW_APPROVAL_DECISIONS.md
    └── TESTING.md
```

## Installation & Local Setup

### Prerequisites
- Java 17+ (JDK 17 or 22)
- Node.js 18+ and npm
- Local PostgreSQL server running on `localhost:5432`
- A Google Gemini API key (never commit or expose it in the frontend)

### 1. Create the Database & Apply the Duplicate-Protection Migration
```sql
CREATE DATABASE invoiceguard_db;
```
After starting the backend once (so Hibernate creates the tables in local dev with `JPA_DDL_AUTO=update`), apply the idempotent PostgreSQL partial unique index migration:
```powershell
psql -h localhost -p 5432 -U postgres -d invoiceguard_db -f backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql
```

### 2. Configure Environment Variables

Spring Boot reads environment variables from the operating system / process environment (it does **not** automatically parse `.env` files). Vite reads `VITE_*` variables from `frontend/.env` during `npm run dev` / `npm run build`.

Templates with placeholder values only are provided at:
- [backend/.env.example](backend/.env.example)
- [frontend/.env.example](frontend/.env.example)

Set backend variables in PowerShell before starting the server:
```powershell
$env:DB_PASSWORD = "your_database_password"
$env:GEMINI_API_KEY = "your_gemini_api_key"
```
Or on macOS/Linux (bash):
```bash
export DB_PASSWORD="your_database_password"
export GEMINI_API_KEY="your_gemini_api_key"
```
Copy `frontend/.env.example` to `frontend/.env` (ignored by Git):
```powershell
Copy-Item frontend\.env.example frontend\.env
```

### 3. Start the Backend
```powershell
cd backend
.\mvnw.cmd spring-boot:run
```
Health check: `http://localhost:8080/api/health`

### 4. Start the Frontend
```powershell
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173`.

## Environment Variable Configuration

### Backend (`backend/src/main/resources/application.properties`)

| Variable | Default | Required | Purpose |
| --- | --- | --- | --- |
| `PORT` | `8080` | No | HTTP server port |
| `DB_URL` | `jdbc:postgresql://localhost:5432/invoiceguard_db` | No | PostgreSQL JDBC URL |
| `DB_USERNAME` | `postgres` | No | PostgreSQL username |
| `DB_PASSWORD` | *(none)* | **Yes** | PostgreSQL password |
| `JPA_DDL_AUTO` | `update` | No | Hibernate schema mode (`validate` recommended in production with managed migrations) |
| `JPA_SHOW_SQL` | `true` | No | Enable SQL logging (`false` recommended in production) |
| `JPA_FORMAT_SQL` | `true` | No | Format logged SQL (`false` recommended in production) |
| `UPLOAD_DIR` | `uploads` | No | Local/volume directory for stored invoice documents |
| `GEMINI_API_KEY` | *(none)* | **Yes** | Google Gemini API key (sent via `x-goog-api-key` header) |
| `GEMINI_MODEL` | `gemini-3.8-flash` | No | Gemini model ID |
| `GEMINI_BASE_URL` | `https://generativelanguage.googleapis.com` | No | Gemini API base URL |
| `GEMINI_TIMEOUT_SECONDS` | `600` | No | Gemini response timeout in seconds (connect timeout is `15s`) |
| `GEMINI_THINKING_LEVEL` | `LOW` | No | Gemini thinking level (`LOW` / `MEDIUM` / `HIGH`) |
| `GEMINI_MAX_OUTPUT_TOKENS` | `4096` | No | Max structured JSON output tokens |
| `GEMINI_MAX_ATTEMPTS` | `3` | No | Max attempts for transient `503`/network retries |
| `GEMINI_STALLED_JOB_MINUTES` | `12` | No | Threshold before a `PROCESSING` job may be retried |
| `VALIDATION_ROUNDING_TOLERANCE` | `0.01` | No | Allowed `BigDecimal` rounding variance |
| `DEMO_CLERK_IDENTITY` | `demo-clerk` | No | Local dev actor recorded in `audit_logs` (no auth yet) |
| `ALLOWED_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | No | Comma-separated CORS allowed origins (no wildcards) |

### Frontend (`frontend/.env`)

| Variable | Default | Purpose |
| --- | --- | --- |
| `VITE_API_BASE_URL` | `http://localhost:8080/api` | Base URL for all Axios calls to the Spring Boot backend |

## API Endpoints

| Method | Endpoint | Success Status | Description |
| --- | --- | --- | --- |
| `GET` | `/api/health` | `200 OK` | Lightweight readiness probe (`status`, `service`, `timestamp`) |
| `POST` | `/api/invoices/upload` | `202 Accepted` / `201 Created` | Multipart upload (`file`). `202` starts async extraction; `201` marks SHA-256 `DUPLICATE` |
| `GET` | `/api/invoices/statistics` | `200 OK` | Database-wide counts by invoice status |
| `GET` | `/api/invoices` | `200 OK` | Paginated list with optional `status`, `search`, `page`, `size`, `sort` |
| `GET` | `/api/invoices/{id}` | `200 OK` | Full invoice details, line items, validation results, duplicate metadata |
| `GET` | `/api/invoices/{id}/file` | `200 OK` | Inline original PDF/image preview (`X-Content-Type-Options: nosniff`) |
| `POST` | `/api/invoices/{id}/retry-extraction` | `202 Accepted` | Retry failed or stalled async extraction without re-uploading |
| `POST` | `/api/invoices/{id}/validate` | `200 OK` | Run deterministic validation and persist updated issues |
| `GET` | `/api/invoices/{id}/validation` | `200 OK` | Retrieve current validation summary and issues |
| `PUT` | `/api/invoices/{id}` | `200 OK` | Edit header/line items (requires `version`), log audit diffs, auto-revalidate |
| `POST` | `/api/invoices/{id}/issues/{issueId}/acknowledge` | `200 OK` | Acknowledge a reviewable `WARNING`/`INFO` issue with a non-blank reason |
| `POST` | `/api/invoices/{id}/approve` | `200 OK` | Approve a `READY_FOR_APPROVAL` invoice (requires `version`, revalidates in-TX) |
| `POST` | `/api/invoices/{id}/reject` | `200 OK` | Reject a non-approved invoice (requires non-blank `reason` and `version`) |
| `GET` | `/api/invoices/{id}/audit-logs` | `200 OK` | Chronological audit trail for an invoice |

## Invoice Processing Workflow

`UPLOADED` → `PROCESSING` → `NEEDS_REVIEW` / `READY_FOR_APPROVAL` / `DUPLICATE` / `EXTRACTION_FAILED` → `APPROVED` or `REJECTED`

- Identical file uploads (`SHA-256`) are saved directly as `DUPLICATE` and skip Gemini.
- New uploads commit `PROCESSING`, return `202 Accepted`, and run Gemini extraction + validation in the background.
- Ordinary validation **never** sets `APPROVED`.
- If extraction fails, clerks may either click **Retry Extraction** or use the **Manual Entry** fallback while viewing the original document; manual entries run through the exact same validation and duplicate checks.

## Duplicate Detection Strategy

1. **SHA-256 file hash (`uploadInvoice`):** Detects byte-identical re-uploads immediately before calling AI.
2. **Conservative normalization (`NormalizationUtil`):** Vendor names are trimmed/lowercased with collapsed whitespace; invoice numbers are trimmed/uppercased while **preserving punctuation and leading zeros**.
3. **Business-level checks (`InvoiceValidationService`):**
   - Same normalized vendor + invoice number as an `APPROVED` invoice → `CONFIRMED_DUPLICATE` (`ERROR`, status `DUPLICATE`).
   - Same normalized vendor + invoice number as a pending invoice → `DUPLICATE_REVIEW_WARNING` (`WARNING`).
   - Same normalized vendor, `totalAmount`, currency, and `invoiceDate` (different number) → `POSSIBLE_DUPLICATE` (`WARNING`).
4. **Concurrency-safe database constraint:** `V1__approved_invoice_unique_index.sql` enforces uniqueness on `(normalized_vendor_name, normalized_invoice_number)` where `status = 'APPROVED'` and rejects blank identifiers.

## AI Extraction & Validation

- **AI Extraction (`GeminiService`):** Sends the raw document inline with `systemInstruction` isolating prompt-injection defenses. Extracts structured JSON (`InvoiceExtractionDto`) without inventing missing data, guessing ambiguous dates, or fabricating confidence scores.
- **Deterministic Validation (`InvoiceValidationService`):** Treats AI output as untrusted input. Verifies math with `BigDecimal` + configurable rounding tolerance, flags tax-inclusive/credit-note patterns for review instead of guessing, reconciles issues idempotently, and preserves explicit clerk warning acknowledgements.

See [docs/ASSUMPTIONS.md](docs/ASSUMPTIONS.md), [docs/REVIEW_APPROVAL_DECISIONS.md](docs/REVIEW_APPROVAL_DECISIONS.md), and [docs/AI_USAGE.md](docs/AI_USAGE.md).

## Testing

### Backend Unit Tests
```powershell
.\backend\mvnw.cmd -B -f .\backend\pom.xml "-Dtest=HealthControllerTest,FileStorageServiceTest,InvoiceServiceTest,InvoiceControllerTest,GeminiServiceTest,InvoiceExtractionServiceTest,InvoiceValidationServiceTest,InvoiceReviewAndApprovalServiceTest" test
```
Latest verified run: **89 tests run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`).

### Frontend Build
```powershell
cd frontend
npm run build
```
Latest verified build: **passed** (`1689 modules transformed`, `dist/` built in `12.63s`).

See [docs/TESTING.md](docs/TESTING.md) for per-suite counts, manual checklists, and concurrent approval test instructions.

## Known Limitations

- **No authentication or RBAC yet:** Uses configurable `DEMO_CLERK_IDENTITY` (`demo-clerk`) for audit records. Add Spring Security / OIDC before production deployment.
- **Local filesystem document storage:** Uploaded files are stored under `UPLOAD_DIR`. Mount a **persistent volume** on cloud hosts or migrate `FileStorageService` to S3/GCS/Azure Blob before production use.
- **Single-instance async job guard:** Duplicate simultaneous extraction prevention uses an in-memory `Set<Long>`. Multi-instance deployments would need a distributed lock or job queue.
- **Manual SQL migration script:** `V1__approved_invoice_unique_index.sql` is applied manually with `psql` (Flyway/Liquibase is not bundled yet).
- **No automated frontend test runner:** `frontend/package.json` currently has build verification (`npm run build`) only — no Vitest/Jest/Playwright suite yet.
- **External AI dependency & data privacy:** Free-tier Gemini API latency/503s/429s can occur; real municipal invoices with PII or bank details require reviewing data-residency and zero-retention terms (see [docs/CUSTOMER_QUESTIONS.md](docs/CUSTOMER_QUESTIONS.md)).
