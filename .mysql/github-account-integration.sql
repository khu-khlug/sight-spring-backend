USE sight;

CREATE TABLE IF NOT EXISTS github_integration (
    member_id BIGINT NOT NULL PRIMARY KEY,
    github_user_id BIGINT NULL UNIQUE,
    credentials TEXT NULL,
    status VARCHAR(16) NOT NULL,
    revoke_after DATETIME(6) NULL,
    INDEX idx_github_integration_revoke_after (revoke_after, member_id)
);

CREATE TABLE IF NOT EXISTS github_integration_attempt (
    member_id BIGINT NOT NULL PRIMARY KEY,
    state VARCHAR(64) NOT NULL,
    verifier VARCHAR(255) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed BOOLEAN NOT NULL,
    INDEX idx_github_integration_attempt_expires (expires_at)
);
