package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.POUCH_MASS_UNSUPPORTED;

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
            operationsPerProduct = copyOperations(operationsPerProduct);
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

        /** The selected tariff row confirms the paper's nominal, rather than measured, grammage. */
        public FinishedOrderMass.PaperDensity nominalDensity() {
            return new FinishedOrderMass.PaperDensity(BigDecimal.valueOf(densityGramsPerSquareMetre),
                    LaminateSpecification.DensityStatus.CONFIRMED);
        }
    }

    enum Chroma {
        COLOR_ONE_SIDE(Map.of(TariffContext.PrintSide.COLOR, 1)),
        COLOR_BOTH_SIDES(Map.of(TariffContext.PrintSide.COLOR, 2)),
        COLOR_AND_MONO(Map.of(TariffContext.PrintSide.COLOR, 1, TariffContext.PrintSide.MONOCHROME, 1)),
        MONO_ONE_SIDE(Map.of(TariffContext.PrintSide.MONOCHROME, 1)),
        MONO_BOTH_SIDES(Map.of(TariffContext.PrintSide.MONOCHROME, 2)),
        NO_PRINTING(Map.of());

        private final Map<TariffContext.PrintSide, Integer> impressions;

        Chroma(Map<TariffContext.PrintSide, Integer> impressions) {
            this.impressions = impressions;
        }

        /** Number of impressions per sheet by required print side. */
        public Map<TariffContext.PrintSide, Integer> impressions() {
            return impressions;
        }
    }

    enum Operation {
        CUTTING(true), ROUND_CORNERS(true), BADGE_HOLE(true),
        CREASING(false), FOLDING(false), PERFORATION(false), DRILLING(false);

        private final boolean fixedPerProduct;

        Operation(boolean fixedPerProduct) {
            this.fixedPerProduct = fixedPerProduct;
        }

        public boolean fixedPerProduct() {
            return fixedPerProduct;
        }
    }

    static Map<Operation, Integer> copyOperations(Map<?, ?> operations) {
        if (operations == null) {
            throw new IllegalArgumentException("The finishing operation map must be present");
        }
        Map<Operation, Integer> validated = new EnumMap<>(Operation.class);
        for (var entry : operations.entrySet()) {
            if (!(entry.getKey() instanceof Operation operation)) {
                throw new IllegalArgumentException("Finishing keys must be Pricing.Operation values");
            }
            if (!(entry.getValue() instanceof Integer count)) {
                throw new IllegalArgumentException("Finishing quantities must be integers");
            }
            if (validated.put(operation, count) != null) {
                throw new IllegalArgumentException("Each finishing operation may be supplied once");
            }
        }
        return Map.copyOf(validated);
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

    /**
     * The planner checks requiredSheets against the order quantity and layout capacity.
     * A present rollWidthMm is the width of the actual roll selected for production lamination.
     * An empty value means the plan specifies no production roll and does not identify the lamination method.
     */
    record ProductionPlan(Layout layout, int requiredSheets, Optional<BigDecimal> rollWidthMm) {
        public ProductionPlan {
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(rollWidthMm, "rollWidthMm");
            if (requiredSheets < 0) {
                throw new IllegalArgumentException("requiredSheets must be non-negative");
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
            FinishedOrderMass.Calculated mass,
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
            requireCompatibleMass(production, mass);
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

    /** Known plan and finished-order mass remain independently available when pricing data is missing. */
    record DataUnavailable(
            List<CalculationIssue> issues,
            Optional<ProductionPlan> production,
            Optional<FinishedOrderMass.Calculated> mass) implements Result {
        public DataUnavailable {
            issues = CalculationIssue.requiredIssues(issues);
            Objects.requireNonNull(production, "production");
            Objects.requireNonNull(mass, "mass");
            if (production.isPresent() && mass.isPresent()) {
                requireCompatibleMass(production.orElseThrow(), mass.orElseThrow());
            }
        }
    }

    private static void requireCompatibleMass(ProductionPlan production, FinishedOrderMass.Calculated mass) {
        if (production.rollWidthMm().isEmpty()) {
            return;
        }
        var laminate = mass.laminate();
        if (laminate instanceof FinishedOrderMass.NotApplicable) {
            throw new IllegalArgumentException("Laminate mass is applicable when the production plan uses a roll");
        }
        if (laminate instanceof FinishedOrderMass.DataUnavailable unavailable
                && unavailable.reasons().contains(POUCH_MASS_UNSUPPORTED)) {
            throw new IllegalArgumentException("Pouch mass diagnostics are incompatible with roll lamination");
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
