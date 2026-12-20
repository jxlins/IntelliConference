CREATE TABLE IF NOT EXISTS conf_task_work (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    conference_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    work_key CHAR(36) NOT NULL,
    revision INT NOT NULL,
    action VARCHAR(16) NOT NULL,
    title VARCHAR(150) NOT NULL,
    assignee BIGINT NOT NULL,
    actor BIGINT NOT NULL,
    note VARCHAR(1000) NOT NULL,
    material VARCHAR(1000) NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_work_revision (conference_id,task_id,work_key,revision),
    KEY ix_work_inbox (conference_id,assignee,action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
