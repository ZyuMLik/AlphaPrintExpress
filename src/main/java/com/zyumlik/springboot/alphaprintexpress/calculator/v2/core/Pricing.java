package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public interface Pricing {
    Result calculate(Request request);

    record Request(
            LayoutInput layout,
            int quantity,
            Paper paper,
            Chroma chroma,
            Lamination lamination,
            Map<Operation, Integer> operationsPerProduct,
            TariffContext tariffs,
            Optional<LongSheetRule> longSheetRule,
            Optional<PriceBasis> requestedPriceBasis) {
        public Request {
            Objects.requireNonNull(layout, "layout");
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
            Objects.requireNonNull(paper, "paper");
            Objects.requireNonNull(chroma, "chroma");
            Objects.requireNonNull(lamination, "lamination");
            operationsPerProduct = Map.copyOf(operationsPerProduct);
            Objects.requireNonNull(tariffs, "tariffs");
            Objects.requireNonNull(longSheetRule, "longSheetRule");
            Objects.requireNonNull(requestedPriceBasis, "requestedPriceBasis");
        }
    }

    record Paper(String tariffPositionKey, int densityGramsPerSquareMetre) {
        public Paper {
            Objects.requireNonNull(tariffPositionKey, "tariffPositionKey");
            if (densityGramsPerSquareMetre <= 0) {
                throw new IllegalArgumentException("densityGramsPerSquareMetre must be positive");
            }
        }
    }

    enum Chroma {
        COLOR_ONE_SIDE, COLOR_BOTH_SIDES, COLOR_AND_MONO, MONO_ONE_SIDE, MONO_BOTH_SIDES
    }

    enum Operation {
        CUTTING, ROUND_CORNERS, BADGE_HOLE, CREASING, FOLDING, PERFORATION, DRILLING
    }

    sealed interface Lamination permits NoLamination, WithLamination {}

    record NoLamination() implements Lamination {}

    /** An empty confirmed roll list differs from unavailable settings. */
    record WithLamination(
            String filmKey,
            int thicknessMicrons,
            List<BigDecimal> availableRollWidthsMm,
            Optional<BigDecimal> assumedCommercialWidthMm) implements Lamination {
        public WithLamination {
            Objects.requireNonNull(filmKey, "filmKey");
            if (thicknessMicrons <= 0) {
                throw new IllegalArgumentException("thicknessMicrons must be positive");
            }
            availableRollWidthsMm = List.copyOf(availableRollWidthsMm);
            Objects.requireNonNull(assumedCommercialWidthMm, "assumedCommercialWidthMm");
        }
    }

    record LongSheetRule(BigDecimal thresholdMm, BigDecimal multiplier) {
        public LongSheetRule {
            Objects.requireNonNull(thresholdMm, "thresholdMm");
            Objects.requireNonNull(multiplier, "multiplier");
        }
    }

    enum PriceBasis {
        PRODUCTION, COMMERCIAL
    }

    sealed interface Result permits Quoted, InvalidInput, DataUnavailable, Infeasible {}

    /** The planner checks requiredSheets against the order quantity and layout capacity. */
    record ProductionPlan(Layout layout, int requiredSheets, Optional<BigDecimal> rollWidthMm) {
        public ProductionPlan {
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(rollWidthMm, "rollWidthMm");
            if (requiredSheets < 0) {
                throw new IllegalArgumentException("requiredSheets must be non-negative");
            }
        }
    }

    record PaperMass(BigDecimal finishedRunGrams, BigDecimal printingSheetsGrams) {
        public PaperMass {
            Objects.requireNonNull(finishedRunGrams, "finishedRunGrams");
            Objects.requireNonNull(printingSheetsGrams, "printingSheetsGrams");
            if (finishedRunGrams.signum() < 0 || printingSheetsGrams.signum() < 0) {
                throw new IllegalArgumentException("Paper mass must be non-negative");
            }
        }
    }

    record PriceTotals(BigDecimal rawTotalRubles, BigDecimal pricePerProductRubles, BigDecimal totalRubles) {
        public PriceTotals {
            Objects.requireNonNull(rawTotalRubles, "rawTotalRubles");
            Objects.requireNonNull(pricePerProductRubles, "pricePerProductRubles");
            Objects.requireNonNull(totalRubles, "totalRubles");
        }
    }

    record CommercialQuote(Layout layout, int requiredSheets, BigDecimal assumedRollWidthMm, PriceTotals totals) {
        public CommercialQuote {
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(assumedRollWidthMm, "assumedRollWidthMm");
            Objects.requireNonNull(totals, "totals");
            if (requiredSheets < 0) {
                throw new IllegalArgumentException("requiredSheets must be non-negative");
            }
        }
    }

    record Quoted(
            ProductionPlan production,
            PaperMass mass,
            PriceTotals productionTotals,
            Optional<CommercialQuote> commercial,
            PriceBasis selectedBasis,
            List<CalculationIssue> warnings) implements Result {
        public Quoted {
            Objects.requireNonNull(production, "production");
            Objects.requireNonNull(mass, "mass");
            Objects.requireNonNull(productionTotals, "productionTotals");
            Objects.requireNonNull(commercial, "commercial");
            Objects.requireNonNull(selectedBasis, "selectedBasis");
            warnings = List.copyOf(warnings);
            if (selectedBasis == PriceBasis.COMMERCIAL && commercial.isEmpty()) {
                throw new IllegalArgumentException("Selecting commercial pricing requires a commercial quote");
            }
        }

        public PriceTotals selectedTotals() {
            return selectedBasis == PriceBasis.PRODUCTION ? productionTotals : commercial.orElseThrow().totals();
        }
    }

    record InvalidInput(List<CalculationIssue> issues) implements Result {
        public InvalidInput {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    /** The application service preserves any completed physical plan and mass when required pricing data is unavailable. */
    record DataUnavailable(
            List<CalculationIssue> issues,
            Optional<ProductionPlan> production,
            Optional<PaperMass> mass) implements Result {
        public DataUnavailable {
            issues = CalculationIssue.requiredIssues(issues);
            Objects.requireNonNull(production, "production");
            Objects.requireNonNull(mass, "mass");
            if (mass.isPresent() && production.isEmpty()) {
                throw new IllegalArgumentException("Paper mass requires a production plan");
            }
        }
    }

    // A commercial estimate, when available, is informational and has no selected price basis.
    record Infeasible(List<CalculationIssue> issues, Optional<CommercialQuote> indicativeEstimate) implements Result {
        public Infeasible {
            issues = CalculationIssue.requiredIssues(issues);
            Objects.requireNonNull(indicativeEstimate, "indicativeEstimate");
        }
    }
}
