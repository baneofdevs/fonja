ALTER TABLE verification_requests
    ADD COLUMN verified_payout_name VARCHAR(255) NULL,
    ADD COLUMN payout_name_reviewed_by BIGINT NULL,
    ADD COLUMN payout_name_reviewed_at DATETIME(6) NULL,
    ADD CONSTRAINT fk_verification_payout_name_reviewer
        FOREIGN KEY (payout_name_reviewed_by) REFERENCES users (id);
