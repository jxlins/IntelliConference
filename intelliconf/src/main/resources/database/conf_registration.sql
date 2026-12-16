CREATE TABLE IF NOT EXISTS conf_registration (
    conference_id BIGINT NOT NULL,
    email VARCHAR(150) NOT NULL,
    name VARCHAR(100) NOT NULL,
    state VARCHAR(16) NOT NULL,
    currency CHAR(3) NOT NULL,
    amount DECIMAL(16,2) NOT NULL,
    receipt VARCHAR(300) NOT NULL DEFAULT '',
    checked_in_at DATETIME NULL,
    revision INT NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id,email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS conf_registration_paper (
    conference_id BIGINT NOT NULL,
    email VARCHAR(150) NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    PRIMARY KEY (conference_id,email,paper_no),
    KEY ix_cover (conference_id,paper_no),
    FOREIGN KEY (conference_id,email) REFERENCES conf_registration(conference_id,email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
