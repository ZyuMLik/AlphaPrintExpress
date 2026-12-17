package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Operation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Orientation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceBasis;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** External read model. Exact decimal values are strings. Integer fields use JSON numbers within the int range. */
public record CalculationResponseDto(
        Order order,
        Branch production,
        Branch commercial,
        PriceSelection selection,
        Mass mass,
        List<DiagnosticDto> diagnostics) {
    public CalculationResponseDto {
        diagnostics = List.copyOf(diagnostics);
    }

    public enum OrderStatus { CALCULATED }
    public enum Currency { RUB }
    public enum LengthUnit { MM }
    public enum MassUnit { G }
    public enum PlanStatus { PLANNED, NO_PLAN, NOT_APPLICABLE }
    public enum FullYieldStatus { CALCULATED, UNAVAILABLE }
    public enum PriceStatus { AVAILABLE, UNAVAILABLE }
    public enum PrintSide { COLOR, MONOCHROME }
    public enum MassStatus { CONFIRMED, ESTIMATED, DATA_UNAVAILABLE, NOT_APPLICABLE, INVALID_INPUT }
    public enum SheetAxis { X, Y }
    public enum ParameterSource { AUTOMATIC, MANUAL }
    public enum CoordinateSystem { PHYSICAL_SHEET }

    public record Order(OrderStatus status, Dimensions productMm, Dimensions sheetMm, int quantity,
                        CalculationRequestDto.Chroma chroma, String intervalMm, ParameterSource sheetSource,
                        ParameterSource intervalSource,
                        Currency currency, LengthUnit lengthUnit, MassUnit massUnit) {}
    public record Dimensions(String width, String height) {}

    public record Branch(PriceBasis basis, PlanStatus status, Layout layout, Lamination lamination, Price price,
                         List<DiagnosticDto> diagnostics,
                         @JsonInclude(JsonInclude.Include.NON_NULL) FullYield fullYield) {
        public Branch(PriceBasis basis, PlanStatus status, Layout layout, Lamination lamination, Price price,
                      List<DiagnosticDto> diagnostics) {
            this(basis, status, layout, lamination, price, diagnostics, null);
        }

        public Branch {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(price, "price");
            diagnostics = List.copyOf(diagnostics);
            boolean planned = status == PlanStatus.PLANNED;
            if (fullYield != null && (!planned || basis != PriceBasis.PRODUCTION)) {
                throw new IllegalArgumentException("Full yield requires the planned production branch");
            }
            if (planned != (layout != null)
                    || (!planned && (lamination != null || price.status() == PriceStatus.AVAILABLE))) {
                throw new IllegalArgumentException("An available price and lamination require a layout");
            }
        }
    }

    /** Quantities and layout refer to the same physical sheets as the parent production branch. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FullYield(FullYieldStatus status, Integer quantity, Integer additionalQuantity,
                            Price price, Mass mass, List<DiagnosticDto> diagnostics) {
        public FullYield {
            Objects.requireNonNull(status, "status");
            diagnostics = List.copyOf(diagnostics);
            if (status == FullYieldStatus.CALCULATED) {
                if (quantity == null || additionalQuantity == null || additionalQuantity <= 0
                        || quantity <= additionalQuantity || price == null || mass == null) {
                    throw new IllegalArgumentException("A calculated full yield requires quantities, price outcome and mass");
                }
            } else if (quantity != null || additionalQuantity != null || price != null || mass != null
                    || diagnostics.isEmpty()) {
                throw new IllegalArgumentException("An unavailable full yield carries diagnostics only");
            }
        }
    }

    /**
     * Physical sheet coordinates start at the common near corner of the original sheet axes.
     * X follows sheet width and Y follows sheet height. The first point is the trim corner of the first product.
     * Capacity is a decimal string because a Core long can exceed JavaScript's safe integer range.
     */
    public record Layout(CoordinateSystem coordinates, String firstProductXMm, String firstProductYMm,
                         String columnStepMm, String rowStepMm, int columns, int rows, String capacity,
                         int requiredSheets, Orientation productOrientation, Orientation feedOrientation) {}

    public record Lamination(Orientation feedOrientation, String rollWidthMm, CoverageBand coverageBand) {}
    public record CoverageBand(SheetAxis axis, String startMm, String widthMm) {}

    public record Price(PriceStatus status, PriceDetails details, List<DiagnosticDto> diagnostics) {
        public Price {
            Objects.requireNonNull(status, "status");
            diagnostics = List.copyOf(diagnostics);
            if ((status == PriceStatus.AVAILABLE) != (details != null)) {
                throw new IllegalArgumentException("Only an available price can carry monetary values");
            }
        }
    }

    public record PriceDetails(Map<PrintSide, Integer> printingMinimumSheets, Integer laminationMinimumSheets,
                               String longSheetMultiplier, String paperRubles, String printingRubles,
                               String laminationRubles, Map<Operation, String> finishingRubles, String rawTotalRubles,
                               String pricePerProductRubles, String totalRubles) {
        public PriceDetails {
            printingMinimumSheets = Map.copyOf(printingMinimumSheets);
            finishingRubles = Map.copyOf(finishingRubles);
        }
    }

    public record PriceSelection(PriceBasis requestedBasis, boolean productionSelectable, boolean commercialSelectable,
                                 @JsonInclude(JsonInclude.Include.ALWAYS) String selectedTotalRubles) {
        public PriceSelection {
            Objects.requireNonNull(requestedBasis, "requestedBasis");
            boolean selectable = requestedBasis == PriceBasis.PRODUCTION ? productionSelectable : commercialSelectable;
            if (selectable != (selectedTotalRubles != null)) {
                throw new IllegalArgumentException("The selected total must match availability of the requested basis");
            }
        }
    }

    public record Mass(Measurement paper, Measurement laminate, Measurement total, List<DiagnosticDto> diagnostics) {
        public Mass {
            diagnostics = List.copyOf(diagnostics);
        }
    }

    public record Measurement(MassStatus status, String grams, List<String> reasons) {
        public Measurement {
            Objects.requireNonNull(status, "status");
            reasons = List.copyOf(reasons);
            boolean measured = status == MassStatus.CONFIRMED || status == MassStatus.ESTIMATED;
            if (measured != (grams != null)) {
                throw new IllegalArgumentException("Grams are present only for a confirmed or estimated mass");
            }
        }
    }
}
