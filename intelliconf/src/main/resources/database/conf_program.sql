CREATE TABLE IF NOT EXISTS conf_program (
    conference_id BIGINT NOT NULL,
    slot_no VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    room VARCHAR(160) NOT NULL,
    speaker VARCHAR(150) NOT NULL,
    chair VARCHAR(150) NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
    starts_at DATETIME NOT NULL,
    ends_at DATETIME NOT NULL,
    audience TEXT NOT NULL,
    outcome VARCHAR(20) NOT NULL,
    presented_by VARCHAR(150) NOT NULL DEFAULT '',
    memo VARCHAR(500) NOT NULL DEFAULT '',
    revision INT NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    PRIMARY KEY (conference_id,slot_no),
    INDEX ix_program_times (conference_id,starts_at,ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS conf_program_change (
    conference_id BIGINT NOT NULL,
    slot_no VARCHAR(64) NOT NULL,
    revision INT NOT NULL,
    summary TEXT NOT NULL,
    recipients TEXT NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id,slot_no,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
