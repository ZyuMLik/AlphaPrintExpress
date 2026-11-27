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

    /** Clean-finished group width, including the spaces between columns. */
    public BigDecimal groupWidthMm() {
        var width = productOrientation == LayoutInput.Orientation.AS_GIVEN ? product.widthMm() : product.heightMm();
        return groupSpanMm(width, columnStepMm, columns);
    }

    /** Clean-finished group height, including the spaces between rows. */
    public BigDecimal groupHeightMm() {
        var height = productOrientation == LayoutInput.Orientation.AS_GIVEN ? product.heightMm() : product.widthMm();
        return groupSpanMm(height, rowStepMm, rows);
    }

    static BigDecimal groupSpanMm(BigDecimal productMm, BigDecimal stepMm, int count) {
        return productMm.add(stepMm.multiply(BigDecimal.valueOf(count - 1L)));
    }
}
