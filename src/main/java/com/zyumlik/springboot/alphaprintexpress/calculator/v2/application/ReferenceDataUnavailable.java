package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import java.util.Objects;

/** An expected failure of a required read-only source. */
public final class ReferenceDataUnavailable extends RuntimeException {
    private final Source source;

    public ReferenceDataUnavailable(Source source) {
        this.source = Objects.requireNonNull(source);
    }

    public Source source() {
        return source;
    }

    public enum Source { PAPER, TECHNOLOGY }
}
