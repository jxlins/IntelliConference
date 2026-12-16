CREATE TABLE IF NOT EXISTS conf_operation (
    conference_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    reference_no VARCHAR(100) NOT NULL,
    label VARCHAR(255) NOT NULL,
    state VARCHAR(20) NOT NULL,
    contact VARCHAR(180) NOT NULL DEFAULT '',
    room VARCHAR(150) NOT NULL DEFAULT '',
    starts_at DATETIME NULL,
    ends_at DATETIME NULL,
    currency CHAR(3) NOT NULL DEFAULT 'CNY',
    amount DECIMAL(16,2) NOT NULL DEFAULT 0,
    memo VARCHAR(1500) NOT NULL DEFAULT '',
    revision INT NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY(conference_id,kind,reference_no),
    KEY ix_operations_state(conference_id,kind,state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
