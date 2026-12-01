package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrderTotalTest {
    @ParameterizedTest
    @CsvSource({"0.7499999999999999999999,0.2,0.6", "0.75,0.3,0.9", "0.7500000000000000000001,0.3,0.9", "0,0.0,0.0"})
    void roundsExactlyOnceAtTheUnitPrice(String raw, String unit, String total) {
        var rawValue = new BigDecimal(raw);
        var price = OrderTotal.calculate(rawValue, 3);
        assertEquals(rawValue, price.rawTotalRubles());
        assertEquals(new BigDecimal(unit), price.pricePerProductRubles());
        assertEquals(new BigDecimal(total), price.totalRubles());
    }

    @Test
    void usesExactArithmeticForMaximumIntQuantityAndAmountsBeyondPrimitiveRanges() {
        var item = new BigDecimal("9999999999999999999999999999999.95");
        var quantity = BigDecimal.valueOf(Integer.MAX_VALUE);
        var price = OrderTotal.calculate(item.multiply(quantity), Integer.MAX_VALUE);
        var rounded = new BigDecimal("10000000000000000000000000000000.0");
        assertEquals(rounded, price.pricePerProductRubles());
        assertEquals(rounded.multiply(quantity), price.totalRubles());
    }

    @Test
    void rejectsNegativeAmountsAndUnsupportedQuantities() {
        assertThrows(IllegalArgumentException.class, () -> OrderTotal.calculate(BigDecimal.ONE.negate(), 1));
        assertThrows(IllegalArgumentException.class, () -> OrderTotal.calculate(BigDecimal.ONE, 0));
    }
}
