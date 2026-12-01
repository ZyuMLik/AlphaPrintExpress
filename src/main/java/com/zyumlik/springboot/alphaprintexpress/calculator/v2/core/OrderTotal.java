package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class OrderTotal {
    private OrderTotal() {}

    public static Pricing.PriceTotals calculate(BigDecimal rawTotalRubles, int quantity) {
        if (rawTotalRubles.signum() < 0 || quantity <= 0) {
            throw new IllegalArgumentException("Order rounding requires a non-negative total and positive quantity");
        }
        var units = BigDecimal.valueOf(quantity);
        var unitPrice = rawTotalRubles.divide(units, 1, RoundingMode.HALF_UP);
        return new Pricing.PriceTotals(rawTotalRubles, unitPrice, unitPrice.multiply(units));
    }
}
