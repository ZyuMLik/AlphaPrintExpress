package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record CalculationIssue(Code code, Optional<String> field, Map<String, String> parameters) {
    public CalculationIssue {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(field, "field");
        parameters = Map.copyOf(parameters);
    }

    public enum Code {
        INVALID_VALUE,
        MISSING_SETTING,
        MISSING_RATE,
        AMBIGUOUS_RATE,
        RATE_SOURCE_NOT_LOADED,
        RATE_READ_FAILED,
        INVALID_RATE,
        DOES_NOT_FIT,
        NO_AUTOMATIC_SHEET_FITS,
        FEED_ORIENTATION_UNSUPPORTED,
        LAYOUT_LIMIT_EXCEEDED,
        COMPATIBILITY_LAYOUT,
        ROLL_CATALOG_UNAVAILABLE,
        NO_COMPATIBLE_ROLL,
        AMBIGUOUS_ROLL_PRIORITY,
        CONFLICTING_ROLL_MATERIAL,
        UNCONFIRMED_PRODUCTION_PLAN,
        INCOMPLETE_LAMINATION_COVERAGE,
        LAMINATION_COVERAGE_REVIEW_REQUIRED,
        LAMINATION_LIMIT_EXCEEDED,
        MASS_LIMIT_EXCEEDED,
        MANUAL_CUT,
        COMMERCIAL_ASSUMPTION
    }

    static List<CalculationIssue> requiredIssues(List<CalculationIssue> issues) {
        var copy = List.copyOf(issues);
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("A failed calculation must carry at least one issue");
        }
        return copy;
    }
}
