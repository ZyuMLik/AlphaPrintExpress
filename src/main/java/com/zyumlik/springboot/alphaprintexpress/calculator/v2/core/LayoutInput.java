package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;

public record LayoutInput(SheetSize sheet, ProductSize product, Settings settings) {
    public LayoutInput {
        Objects.requireNonNull(sheet, "sheet");
        Objects.requireNonNull(product, "product");
        Objects.requireNonNull(settings, "settings");
    }

    public record SheetSize(BigDecimal widthMm, BigDecimal heightMm) {
        public SheetSize {
            requirePositive(widthMm, "widthMm");
            requirePositive(heightMm, "heightMm");
        }
    }

    public record ProductSize(BigDecimal widthMm, BigDecimal heightMm) {
        public ProductSize {
            requirePositive(widthMm, "widthMm");
            requirePositive(heightMm, "heightMm");
        }
    }

    public enum Orientation {
        AS_GIVEN, ROTATED_90
    }

    public record EdgesMm(BigDecimal left, BigDecimal right, BigDecimal leading, BigDecimal trailing) {
        public EdgesMm {
            requireNonNegative(left, "left");
            requireNonNegative(right, "right");
            requireNonNegative(leading, "leading");
            requireNonNegative(trailing, "trailing");
        }
    }

    // Edges are expressed in feed coordinates. The individual offsets remain separate.
    public record Settings(
            EdgesMm printMargins,
            EdgesMm bleed,
            EdgesMm cutMarkReserve,
            BigDecimal cutMarkIntervalMm,
            Set<Orientation> allowedFeedOrientations,
            Set<Orientation> allowedProductOrientations) {
        public Settings {
            Objects.requireNonNull(printMargins, "printMargins");
            Objects.requireNonNull(bleed, "bleed");
            Objects.requireNonNull(cutMarkReserve, "cutMarkReserve");
            requireNonNegative(cutMarkIntervalMm, "cutMarkIntervalMm");
            allowedFeedOrientations = Set.copyOf(allowedFeedOrientations);
            allowedProductOrientations = Set.copyOf(allowedProductOrientations);
        }
    }

    private static void requirePositive(BigDecimal value, String name) {
        if (Objects.requireNonNull(value, name).signum() <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireNonNegative(BigDecimal value, String name) {
        if (Objects.requireNonNull(value, name).signum() < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
    }
}
