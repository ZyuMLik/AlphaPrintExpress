package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public interface Cutting {
    Result calculate(Request request);

    /** An absent quantity requests capacity only. An absent orientation allows automatic selection. */
    record Request(LayoutInput layout, OptionalInt quantity, Optional<LayoutInput.Orientation> productOrientation) {
        public Request {
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(productOrientation, "productOrientation");
        }

        public Request(LayoutInput layout, OptionalInt quantity) {
            this(layout, quantity, Optional.empty());
        }
    }

    sealed interface Result permits Success, InvalidInput, DataUnavailable, Infeasible {}

    record Success(Layout layout, OptionalInt requiredSheets, List<CalculationIssue> warnings) implements Result {
        public Success {
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(requiredSheets, "requiredSheets");
            if (requiredSheets.isPresent() && requiredSheets.getAsInt() < 0) {
                throw new IllegalArgumentException("requiredSheets must be non-negative");
            }
            warnings = List.copyOf(warnings);
        }
    }

    record InvalidInput(List<CalculationIssue> issues) implements Result {
        public InvalidInput {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    record DataUnavailable(List<CalculationIssue> issues) implements Result {
        public DataUnavailable {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    record Infeasible(List<CalculationIssue> issues) implements Result {
        public Infeasible {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }
}
