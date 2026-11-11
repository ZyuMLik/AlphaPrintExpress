package com.zyumlik.springboot.alphaprintexpress.service;

public class PaperWriteException extends RuntimeException {
    public enum Reason { NOT_FOUND, UNKNOWN_OFFICE, UNTRACKED_STOCK, NEGATIVE_STOCK, STOCK_OVERFLOW }

    private final Reason reason;

    public PaperWriteException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
