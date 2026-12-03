package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import java.util.List;

/** Selection metadata shared by both price lists. Rates are resolved when the order is submitted. */
public interface PaperPositionSource {
    List<Row> read();

    record Row(int id, String name, int densityGsm, String historicalFormatLabel) {}
}
