CREATE TABLE IF NOT EXISTS conf_tool_run (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    conference_id BIGINT NOT NULL,
    task_id BIGINT NULL,
    actor VARCHAR(100) NOT NULL,
    tool_code VARCHAR(32) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    input_digest CHAR(64) NOT NULL,
    state VARCHAR(20) NOT NULL DEFAULT 'RUNNING',
    summary VARCHAR(255) NOT NULL DEFAULT '',
    created_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),
    finished_at TIMESTAMP(3) NULL,
    UNIQUE KEY uk_run (conference_id, tool_code, request_id),
    INDEX ix_recent (conference_id, task_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
