CREATE TABLE IF NOT EXISTS conference_invitation_config (
  id BIGINT NOT NULL AUTO_INCREMENT,
  conference_id BIGINT NOT NULL,
  generator_conference_id BIGINT NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 0,
  public_api_key VARCHAR(128) NOT NULL,
  create_time DATETIME NULL,
  update_time DATETIME NULL,
  del_flag TINYINT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_conference_invitation_config (conference_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
