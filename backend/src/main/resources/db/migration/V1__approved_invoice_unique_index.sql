-- Idempotent PostgreSQL migration for database-level duplicate approval protection.
-- Table: invoices
-- Columns verified against com.invoiceguard.entity.Invoice:
--   status, normalized_vendor_name, normalized_invoice_number
--
-- Does NOT delete or modify any existing invoice records.
--
-- Execution example (PowerShell):
--   psql -h localhost -p 5432 -U postgres -d invoiceguard_db -f backend/src/main/resources/db/migration/V1__approved_invoice_unique_index.sql

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_invoices_approved_identifiers_not_blank'
    ) THEN
        ALTER TABLE invoices
            ADD CONSTRAINT chk_invoices_approved_identifiers_not_blank
            CHECK (
                status <> 'APPROVED'
                OR (
                    normalized_vendor_name IS NOT NULL
                    AND BTRIM(normalized_vendor_name) <> ''
                    AND normalized_invoice_number IS NOT NULL
                    AND BTRIM(normalized_invoice_number) <> ''
                )
            );
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_invoices_approved_vendor_number
    ON invoices (normalized_vendor_name, normalized_invoice_number)
    WHERE status = 'APPROVED'
      AND normalized_vendor_name IS NOT NULL
      AND BTRIM(normalized_vendor_name) <> ''
      AND normalized_invoice_number IS NOT NULL
      AND BTRIM(normalized_invoice_number) <> '';
