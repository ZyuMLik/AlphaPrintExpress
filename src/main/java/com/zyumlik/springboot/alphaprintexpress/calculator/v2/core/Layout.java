package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.Objects;

/** A regular grid in feed coordinates, measured from the physical corner of the sheet. */
public record Layout(
        LayoutInput.SheetSize sheet,
        LayoutInput.ProductSize product,
        LayoutInput.Orientation feedOrientation,
        LayoutInput.Orientation productOrientation,
        BigDecimal firstProductXMm,
        BigDecimal firstProductYMm,
        BigDecimal columnStepMm,
        BigDecimal rowStepMm,
        int columns,
        int rows) {
    public Layout {
        Objects.requireNonNull(sheet, "sheet");
        Objects.requireNonNull(product, "product");
        Objects.requireNonNull(feedOrientation, "feedOrientation");
        Objects.requireNonNull(productOrientation, "productOrientation");
        Objects.requireNonNull(firstProductXMm, "firstProductXMm");
        Objects.requireNonNull(firstProductYMm, "firstProductYMm");
        Objects.requireNonNull(columnStepMm, "columnStepMm");
        Objects.requireNonNull(rowStepMm, "rowStepMm");
        if (columns <= 0 || rows <= 0) {
            throw new IllegalArgumentException("A layout must have at least one row and one column");
        }
        if (columns > 1 && columnStepMm.signum() <= 0) {
            throw new IllegalArgumentException("columnStepMm must be positive for multiple columns");
        }
        if (rows > 1 && rowStepMm.signum() <= 0) {
            throw new IllegalArgumentException("rowStepMm must be positive for multiple rows");
        }
    }

    public long capacity() {
        return (long) columns * rows;
    }
}
