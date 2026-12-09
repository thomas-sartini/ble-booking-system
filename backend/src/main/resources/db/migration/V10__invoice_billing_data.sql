ALTER TABLE invoice
    ADD COLUMN calculation_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN pdf_data BYTEA,
    ADD COLUMN status_changed_at TIMESTAMPTZ,
    ADD COLUMN status_changed_by BIGINT REFERENCES "user"(id) ON DELETE SET NULL;

ALTER TABLE invoice ALTER COLUMN pdf_file_path DROP NOT NULL;

CREATE SEQUENCE invoice_number_seq START WITH 1 INCREMENT BY 1;
