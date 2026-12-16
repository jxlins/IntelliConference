CREATE TABLE IF NOT EXISTS conf_paper_decision (
    conference_id BIGINT NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    revision INT NOT NULL,
    previous_result VARCHAR(24) NOT NULL,
    proposed_result VARCHAR(24) NOT NULL,
    proposer VARCHAR(100) NOT NULL,
    reason VARCHAR(2000) NOT NULL,
    state VARCHAR(20) NOT NULL DEFAULT 'SUBMITTED',
    proposed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    checked_by VARCHAR(100),
    check_note VARCHAR(2000),
    checked_at DATETIME,
    PRIMARY KEY (conference_id,paper_no,revision),
    FOREIGN KEY (conference_id,paper_no) REFERENCES conf_paper(conference_id,paper_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
