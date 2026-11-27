package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.Objects;

/** Total empirical deductions on the sheet axes for Calculator 1.0 compatibility. */
public record CompatibilityProfile(BigDecimal widthDeductionMm, BigDecimal heightDeductionMm) {
    public static final CompatibilityProfile CALCULATOR_1_0 =
            new CompatibilityProfile(new BigDecimal("7.5"), new BigDecimal("7.5"));

    public CompatibilityProfile {
        Objects.requireNonNull(widthDeductionMm, "widthDeductionMm");
        Objects.requireNonNull(heightDeductionMm, "heightDeductionMm");
        if (widthDeductionMm.signum() < 0 || heightDeductionMm.signum() < 0) {
            throw new IllegalArgumentException("Sheet deductions must be non-negative");
        }
    }
}
