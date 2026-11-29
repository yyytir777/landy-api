ALTER TABLE contract_ocr_documents
    ADD COLUMN result_notification_suppressed BOOLEAN NOT NULL DEFAULT FALSE;
