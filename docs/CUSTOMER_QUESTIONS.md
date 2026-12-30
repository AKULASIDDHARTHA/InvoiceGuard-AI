# Customer Discovery Questions — InvoiceGuard AI

This document separates **confirmed requirements** from **working assumptions** and lists open questions to confirm with the city council accounts payable team before moving InvoiceGuard AI from demonstration to production.

## 1. Confirmed Requirements (Baseline Scope)
- Accept supplier invoice uploads in **PDF, JPG, JPEG, and PNG** formats (up to **10 MB**).
- Extract supplier details, invoice numbers, dates, currency, totals, and line items using AI (**Gemini API**).
- Independently verify extracted figures using deterministic server-side math (`BigDecimal`) and business rules.
- Detect both **exact file duplicates** (SHA-256) and **business-identity duplicates** (vendor + invoice number).
- Present the original document alongside editable extracted fields, line items, and validation issues for human review.
- Never automatically approve an invoice; require explicit human approval with duplicate-approval protection.
- Record chronological audit history for uploads, extraction, validation, edits, warning acknowledgements, approvals, and rejections.
- Approval records the clerk's decision only — it does **not** initiate or simulate financial payments.

## 2. Working Assumptions (To Be Confirmed)
- See [ASSUMPTIONS.md](ASSUMPTIONS.md) for all financial validation assumptions (tax-exclusive default, `0.01` rounding tolerance, ISO 4217 currency validation, `null` tax/discount not treated as `0`, conservative identifier normalization).
- See [REVIEW_APPROVAL_DECISIONS.md](REVIEW_APPROVAL_DECISIONS.md) for review, acknowledgement, concurrency, and `demo-clerk` identity assumptions.

## 3. Open Questions for the Accounts Team

### Tax, Pricing & Financial Rules
1. **Tax-inclusive vs. tax-exclusive invoices:** What percentage of supplier invoices are tax-inclusive (e.g., VAT/GST included in line totals)? Should InvoiceGuard support selecting a pricing mode per invoice or per supplier?
2. **Additional charges:** How should freight, shipping, handling fees, rounding adjustments, and withholding tax be represented when reconciling `subtotal` to `totalAmount`?
3. **Credit notes and refunds:** Should negative-total invoices (credit notes) use a separate document type and link to the original invoice?
4. **Multi-currency rounding:** Which currencies does the council actually pay in? Do you process 0-decimal (e.g., `JPY`) or 3-decimal (e.g., `KWD`/`BHD`) currencies where a `0.01` tolerance should be adjusted?
5. **Line-item tax:** Do suppliers apply mixed tax rates per line item? If so, should tax rate and tax amount be captured on each `invoice_items` row?

### Duplicate Policy & Matching
6. **Vendor name aliasing:** How should trading names vs. legal entity names be matched (e.g., `"Acme Ltd"` vs. `"Acme Limited"`), or will the system integrate with an approved vendor master table (e.g., using tax/VAT registration numbers)?
7. **Re-issued / corrected invoices:** If a supplier sends a revised invoice using the same invoice number (e.g., after a rejection), should the policy allow approving it if the previous record was `REJECTED`? (The current partial unique index only blocks duplicate `APPROVED` records.)
8. **Possible duplicate threshold:** What rules define a "possible duplicate" beyond matching normalized vendor, total amount, currency, and invoice date (e.g., ±N days date window)?

### Approval Workflow, Controls & Integration
9. **Purchase Order (PO) & Goods Receipt matching:** Is 2-way or 3-way matching against POs and Goods Received Notes required?
10. **Authentication, RBAC & Segregation of Duties:** Which identity provider (SSO / OIDC / Active Directory) should replace `demo-clerk`? Should there be tiered approval limits (e.g., Clerk → Supervisor → Finance Director above a threshold)?
11. **ERP / Payment export:** Once an invoice is `APPROVED`, how should approved data flow to the finance/ERP system (CSV export, webhook, REST API)?
12. **Mandatory rejection categories:** Should rejection reasons use standardized dropdown codes (e.g., duplicate, pricing dispute, wrong PO) alongside free text?

### Compliance, Retention & Data Governance
13. **External AI data residency & privacy:** May real supplier invoices containing bank details or PII be sent to Google Gemini API, or is a zero-data-retention enterprise agreement / region-pinned / private model required?
14. **Document retention & storage:** How many years must original invoices and audit logs be retained (commonly 6–7+ years for public bodies), and which object storage service (S3, GCS, Azure Blob) is approved?
15. **Accessibility & localization:** Are specific public-sector accessibility standards (e.g., WCAG 2.1 AA) or multi-language invoice OCR requirements mandatory?
