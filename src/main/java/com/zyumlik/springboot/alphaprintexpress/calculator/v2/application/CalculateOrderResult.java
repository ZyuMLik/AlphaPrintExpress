package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;

import java.util.List;
import java.util.Objects;

public sealed interface CalculateOrderResult permits CalculateOrderResult.Calculated, CalculateOrderResult.Rejected {
    record Calculated(OrderCalculator.Result result) implements CalculateOrderResult {
        public Calculated {
            Objects.requireNonNull(result, "result");
        }
    }

    record Rejected(Reason reason, List<CalculationIssue> issues) implements CalculateOrderResult {
        public Rejected {
            Objects.requireNonNull(reason, "reason");
            issues = List.copyOf(issues);
            if (issues.isEmpty()) {
                throw new IllegalArgumentException("A rejected order must have at least one issue");
            }
        }
    }

    enum Reason { INVALID_INPUT, ACCESS_DENIED, TECHNOLOGY_UNAVAILABLE, ACTIVE_TRANSACTION }
}
