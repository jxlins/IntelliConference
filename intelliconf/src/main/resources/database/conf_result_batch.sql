CREATE TABLE IF NOT EXISTS conf_result_batch (
    conference_id BIGINT NOT NULL,
    version INT NOT NULL,
    source_label VARCHAR(200) NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    changes JSON NOT NULL,
    total_count INT NOT NULL,
    accepted_count INT NOT NULL,
    pending_count INT NOT NULL,
    receipt_ref VARCHAR(100) NULL,
    signed_by VARCHAR(100) NULL,
    signed_at TIMESTAMP NULL,
    PRIMARY KEY (conference_id,version),
    UNIQUE KEY uk_result_receipt (conference_id,receipt_ref)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
