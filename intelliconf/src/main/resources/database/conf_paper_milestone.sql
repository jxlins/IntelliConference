CREATE TABLE IF NOT EXISTS conf_paper_milestone (
    conference_id BIGINT NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    kind VARCHAR(24) NOT NULL,
    revision INT NOT NULL,
    confirmed BOOLEAN NOT NULL,
    evidence VARCHAR(300) NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id,paper_no,kind,revision),
    FOREIGN KEY (conference_id,paper_no) REFERENCES conf_paper(conference_id,paper_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
