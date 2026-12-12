-- Opt-in toggle for auto-logging high-confidence new application emails without waiting in review_queue_item

ALTER TABLE email_connection
    ADD COLUMN IF NOT EXISTS auto_log_applications BOOLEAN NOT NULL DEFAULT FALSE;
