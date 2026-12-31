USE sight;

CREATE TABLE IF NOT EXISTS github_public_api_usage (
    id BIGINT NOT NULL,
    count_start_at DATETIME(6) NOT NULL,
    used_count INT NOT NULL,
    pending_count INT NOT NULL,
    reset_at DATETIME(6) NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS github_refresh_limit (
    id VARCHAR(64) NOT NULL,
    window_started_at DATETIME(6) NOT NULL,
    request_count INT NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS github_fetch_control (
    id BIGINT NOT NULL,
    next_allowed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS github_fetch_permit (
    id BIGINT NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_github_fetch_permit_expires_at (expires_at)
) ENGINE=InnoDB;
