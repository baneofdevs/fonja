ALTER TABLE verification_requests
    ADD COLUMN provider_check_status VARCHAR(32) NOT NULL DEFAULT 'NOT_CHECKED',
    ADD COLUMN provider_checked_at DATETIME(6) NULL,
    ADD COLUMN provider_check_attempts INT NOT NULL DEFAULT 0;
