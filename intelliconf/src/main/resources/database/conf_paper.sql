CREATE TABLE IF NOT EXISTS conf_paper (
    conference_id BIGINT NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    title VARCHAR(1000) NOT NULL,
    decision VARCHAR(24) NOT NULL,
    imported_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id, paper_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS conf_paper_author (
    conference_id BIGINT NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    position_no INT NOT NULL,
    contact_id BIGINT NOT NULL,
    PRIMARY KEY (conference_id, paper_no, position_no),
    UNIQUE KEY uk_paper_contact (conference_id, paper_no, contact_id),
    CONSTRAINT fk_paper_author_paper FOREIGN KEY (conference_id, paper_no)
        REFERENCES conf_paper (conference_id, paper_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
