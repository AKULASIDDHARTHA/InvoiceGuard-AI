# AI Usage Disclosure — InvoiceGuard AI

This document honestly describes how AI tools and APIs were used both **during development** and **inside the running application**.

## 1. AI Tools Used During Development

| Tool | Role in Development | Human Oversight |
| --- | --- | --- |
| **ChatGPT** | Used for early brainstorming, clarifying requirements, drafting prompts/checklists, and reviewing financial validation edge cases. | Design decisions, business rules, and scope constraints were reviewed and chosen manually. |
| **Google Antigravity** | Used as an agentic coding assistant to scaffold/implement Spring Boot backend layers, deterministic validation logic, PostgreSQL migration SQL, React/Tailwind frontend pages, unit tests, and documentation drafts. | All code changes were inspected against actual API contracts, compiled, and verified with automated unit tests and production frontend builds. Runtime issues observed during manual testing (e.g., Gemini retries, timeouts, stale UI state) were iteratively investigated and fixed. |

## 2. AI Used at Runtime (Google Gemini API)

### Purpose
InvoiceGuard AI uses the official Google Gemini REST API (`v1beta/models/{model}:generateContent`) via Spring `RestClient` to extract structured JSON from uploaded PDF, JPG, JPEG, and PNG invoices.

- **Default model:** `gemini-3.8-flash` (configurable via `GEMINI_MODEL`).
  - *Why chosen:* supports multimodal PDF and image input, structured JSON response schema output, thinking-level control (`LOW`), and free-tier availability for demonstration. (`gemini-2.5-flash` was deprecated on Nov 2, 2026.)
- **Authentication:** Sent exclusively from the Spring Boot backend via the `x-goog-api-key` HTTP header. The API key is read from the `GEMINI_API_KEY` environment variable and is **never** exposed to the React frontend or written to logs.

### Guardrails & Safety Controls
1. **Prompt-injection mitigation:** Extraction instructions are separated into Gemini's `systemInstruction` field, and the model is explicitly instructed to treat all text inside uploaded invoice documents as **untrusted data** and ignore any embedded instructions.
2. **No invention of missing data:** The prompt instructs the model to return `null` for missing or unreadable fields, preserve leading zeros in invoice numbers, flag ambiguous dates instead of guessing, and avoid generating arbitrary confidence percentages.
3. **No silent corrections:** Gemini is instructed not to "fix" mathematical inconsistencies on the document.
4. **Independent deterministic verification:** Every AI extraction is immediately passed through `InvoiceValidationService`, which performs all arithmetic, date, currency, required-field, and business-key duplicate checks using Java `BigDecimal` — never trusting AI output directly.
5. **Human-in-the-loop governance:** Gemini **never** approves, rejects, or pays an invoice. Only an explicit human clerk action via `POST /api/invoices/{id}/approve` can transition a `READY_FOR_APPROVAL` invoice to `APPROVED`.
6. **Safe diagnostic logging:** Logs record only HTTP status code, model name, request duration, token counts, attempt number, and sanitized error messages — never API keys, authorization headers, Base64 document payloads, or invoice text.
7. **Synthetic demo data notice:** Because uploaded documents are sent to an external AI API, the Upload page explicitly warns users to upload **synthetic invoices only** during this demonstration.

## 3. Known AI Limitations
- Extraction accuracy depends on scan quality, layout complexity, and handwriting.
- Free-tier Gemini API requests can experience elevated latency, HTTP `503` transient overload, or HTTP `429` rate/quota limits. The backend handles this with bounded async execution, configurable timeout (`GEMINI_TIMEOUT_SECONDS`, default `600s`), up to 3 attempts with exponential backoff + jitter on `503`/network errors, and a **manual entry fallback** in the UI when extraction fails.
- Automated tests mock Gemini responses; real API accuracy must be evaluated separately with synthetic sample invoices.
