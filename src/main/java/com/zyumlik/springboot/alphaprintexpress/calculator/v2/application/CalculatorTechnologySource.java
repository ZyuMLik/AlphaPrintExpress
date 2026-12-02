package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

/** Supplies a trusted technology revision for one calculation. */
public interface CalculatorTechnologySource {
    CalculatorTechnologySnapshot snapshot();
}
