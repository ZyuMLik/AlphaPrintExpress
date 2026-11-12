package com.zyumlik.springboot.alphaprintexpress.service;

/** Separate from field validation so HTML forms cannot turn an admission refusal into a successful page. */
public class PaperWriteModeException extends RuntimeException {
    public enum Code { PAPER_WRITES_PAUSED, PAPER_LEGACY_WRITE_DISABLED, PAPER_PROTECTED_WRITE_DISABLED }

    private final Code code;

    public PaperWriteModeException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
