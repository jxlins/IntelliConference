CREATE TABLE IF NOT EXISTS conf_program_move (
    conference_id BIGINT NOT NULL,
    slot_no VARCHAR(64) NOT NULL,
    revision INT NOT NULL,
    old_room VARCHAR(160) NOT NULL,
    old_start DATETIME NOT NULL,
    old_end DATETIME NOT NULL,
    new_room VARCHAR(160) NOT NULL,
    new_start DATETIME NOT NULL,
    new_end DATETIME NOT NULL,
    changed_by VARCHAR(100) NOT NULL,
    changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (conference_id,slot_no,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
