CREATE TABLE IF NOT EXISTS conf_task_notice (
    conference_id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    event_key VARCHAR(150) NOT NULL,
    task_id BIGINT NOT NULL,
    reminded_by BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at DATETIME NULL,
    PRIMARY KEY (conference_id,recipient_id,event_key),
    KEY ix_notice_task (conference_id,task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
