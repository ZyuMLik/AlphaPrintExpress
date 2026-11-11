package com.zyumlik.springboot.alphaprintexpress.service;

public class PaperEditorException extends RuntimeException {
    public enum Code {
        PRECONDITION_REQUIRED, INVALID_PAPER_REQUEST, IDEMPOTENCY_KEY_REUSED, PAPER_VERSION_CONFLICT,
        PAPER_OFFICE_CONFLICT
    }

    private final Code code;
    private final String field;
    private final Long currentVersion;

    public PaperEditorException(Code code, String message, String field, Long currentVersion) {
        super(message);
        this.code = code;
        this.field = field;
        this.currentVersion = currentVersion;
    }

    public Code code() { return code; }
    public String field() { return field; }
    public Long currentVersion() { return currentVersion; }
}
