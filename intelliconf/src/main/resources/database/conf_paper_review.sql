CREATE TABLE IF NOT EXISTS conf_paper_review (
    conference_id BIGINT NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    reviewer_id BIGINT NOT NULL,
    state VARCHAR(24) NOT NULL,
    due_date DATE NOT NULL,
    note VARCHAR(2000) NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id, paper_no, reviewer_id),
    KEY ix_review_due (conference_id, state, due_date),
    FOREIGN KEY (conference_id, paper_no) REFERENCES conf_paper(conference_id, paper_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS conf_paper_event (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    conference_id BIGINT NOT NULL,
    paper_no VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    action_code VARCHAR(32) NOT NULL,
    actor VARCHAR(100) NOT NULL,
    detail VARCHAR(2500) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    KEY ix_paper_history (conference_id, paper_no, id),
    FOREIGN KEY (conference_id, paper_no) REFERENCES conf_paper(conference_id, paper_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
