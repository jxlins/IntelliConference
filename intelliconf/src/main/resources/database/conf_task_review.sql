CREATE TABLE IF NOT EXISTS conf_task_review (
    conference_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    revision INT NOT NULL COMMENT '0 为审核人设置，正数为提交版本',
    reviewer_id BIGINT NULL,
    submitter_id BIGINT NULL,
    description TEXT NULL,
    material TEXT NULL,
    state VARCHAR(16) NOT NULL,
    decision_note TEXT NULL,
    decided_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id,task_id,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS conf_task_receipt (
    conference_id BIGINT NOT NULL,
    target_id BIGINT NOT NULL,
    source_id BIGINT NOT NULL,
    revision INT NOT NULL,
    receiver_id BIGINT NOT NULL,
    received_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id,target_id,source_id,revision,receiver_id),
    FOREIGN KEY (conference_id,source_id,revision)
        REFERENCES conf_task_review(conference_id,task_id,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
