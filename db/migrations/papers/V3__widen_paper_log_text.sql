SET SESSION lock_wait_timeout = 15;

ALTER TABLE paper_logs
    MODIFY COLUMN paper_old TEXT NULL,
    MODIFY COLUMN paper_update TEXT NULL,
    MODIFY COLUMN paper_correction TEXT NULL,
    ALGORITHM=COPY,
    LOCK=SHARED;
