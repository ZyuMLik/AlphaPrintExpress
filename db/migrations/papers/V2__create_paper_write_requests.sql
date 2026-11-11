CREATE TABLE paper_write_requests (
    actor_id INT NOT NULL,
    operation_key BINARY(16) NOT NULL,
    operation_kind VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_format SMALLINT UNSIGNED NOT NULL,
    request_hash BINARY(32) NOT NULL,
    paper_id INT NULL,
    journal_id BIGINT NULL,
    response_status SMALLINT UNSIGNED NULL,
    response_type VARCHAR(100) NULL,
    response_location VARCHAR(512) NULL,
    response_body BLOB NULL,
    created_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NULL,
    PRIMARY KEY (actor_id, operation_key),
    KEY idx_paper_write_requests_paper (paper_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
