package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderRoundingContractTest {
    @ParameterizedTest
    @CsvSource({
            "0.7499, 3, 0.2, 0.6",
            "0.75,   3, 0.3, 0.9",
            "0.7501, 3, 0.3, 0.9",
            "1.05,   3, 0.4, 1.2",
            "100.93, 61, 1.7, 103.7"
    })
    void approvedDecimalExamples(String raw, int quantity, String expectedPerProduct, String expectedTotal) {
        // Reference calculation until a production OrderTotal exists.
        BigDecimal quantityAsDecimal = BigDecimal.valueOf(quantity);
        BigDecimal perProduct = new BigDecimal(raw).divide(quantityAsDecimal, 1, RoundingMode.HALF_UP);

        assertEquals(new BigDecimal(expectedPerProduct), perProduct);
        assertEquals(new BigDecimal(expectedTotal), perProduct.multiply(quantityAsDecimal));
    }
}
