CREATE TABLE agency_tariff_operations (
    operation_id BINARY(16) NOT NULL PRIMARY KEY,
    actor_id INT NOT NULL,
    actor_instance_uuid BINARY(16) NOT NULL,
    tariff_id INT NOT NULL,
    tariff_instance_uuid BINARY(16) NOT NULL,
    request_format SMALLINT NOT NULL,
    request_hash BINARY(32) NOT NULL,
    state VARCHAR(12) NOT NULL,
    result_format SMALLINT NULL,
    result_code VARCHAR(48) NULL,
    result_body BLOB NULL,
    created_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NULL
) ${agencyEngine};
