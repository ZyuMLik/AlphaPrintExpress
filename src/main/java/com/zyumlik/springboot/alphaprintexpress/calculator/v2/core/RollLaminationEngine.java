package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;

/** Physical consumption and coverage for a whole-sheet, two-sided roll pass. */
public final class RollLaminationEngine {
    private static final int SIDES = 2;
    private static final BigDecimal TWO = BigDecimal.valueOf(SIDES);

    public record Roll(String materialKey, BigDecimal widthMm, int thicknessMicrons) {
        public Roll {
            Objects.requireNonNull(materialKey, "materialKey");
            Objects.requireNonNull(widthMm, "widthMm");
        }
    }

    /** Feed orientation is relative to the stored physical sheet dimensions. */
    public record Request(
            LayoutInput.SheetSize sheet,
            LayoutInput.Orientation feedOrientation,
            Roll roll,
            int sheetCount,
            OptionalInt finishedQuantity,
            Optional<Layout> layout) {
        public Request {
            Objects.requireNonNull(sheet, "sheet");
            Objects.requireNonNull(feedOrientation, "feedOrientation");
            Objects.requireNonNull(roll, "roll");
            Objects.requireNonNull(finishedQuantity, "finishedQuantity");
            Objects.requireNonNull(layout, "layout");
        }
    }

    /** The stripe on the paper. Coordinates are measured across the feed from the sheet edge. */
    public record Band(BigDecimal sheetAcrossMm, BigDecimal feedLengthMm, BigDecimal startMm, BigDecimal widthMm) {
        public BigDecimal endMm() {
            return startMm.add(widthMm);
        }

        public BigDecimal paperAreaPerSheetPerSideMm2() {
            return widthMm.multiply(feedLengthMm);
        }
    }

    public record ProductCoverage(
            long positionsPerSheet,
            long fullyCoveredPositionsPerSheet,
            Optional<BigDecimal> finishedAreaBothSidesMm2) {}

    public record Plan(
            LayoutInput.SheetSize sheet,
            LayoutInput.Orientation feedOrientation,
            Roll roll,
            int sheetCount,
            OptionalInt finishedQuantity,
            Band band,
            BigDecimal filmConsumedBothSidesMm2,
            BigDecimal paperCoveredBothSidesMm2,
            Optional<ProductCoverage> products) {
        public int sides() {
            return SIDES;
        }
    }

    public sealed interface Result permits Success, CoverageReviewRequired, InvalidInput {}

    public record Success(Plan plan) implements Result {}

    /** The physical quantities are calculable, but the placement needs a production decision. */
    public record CoverageReviewRequired(Plan plan, CalculationIssue warning) implements Result {}

    public record InvalidInput(List<CalculationIssue> issues) implements Result {
        public InvalidInput {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    public Result calculate(Request request) {
        if (request.sheetCount() <= 0) {
            return invalid("sheetCount");
        }
        if (request.finishedQuantity().isPresent() && request.finishedQuantity().getAsInt() <= 0) {
            return invalid("finishedQuantity");
        }
        if (request.roll().widthMm().signum() <= 0) {
            return invalid("roll.widthMm");
        }
        if (request.roll().thicknessMicrons() <= 0) {
            return invalid("roll.thicknessMicrons");
        }
        if (request.roll().materialKey().isBlank()) {
            return invalid("roll.materialKey");
        }
        try {
            return calculateValidated(request);
        } catch (ArithmeticException outOfRange) {
            return new InvalidInput(List.of(issue(CalculationIssue.Code.LAMINATION_LIMIT_EXCEEDED, "lamination", Map.of())));
        }
    }

    private Result calculateValidated(Request request) {
        var sheet = request.sheet();
        boolean originalFeed = request.feedOrientation() == AS_GIVEN;
        var across = originalFeed ? sheet.widthMm() : sheet.heightMm();
        var along = originalFeed ? sheet.heightMm() : sheet.widthMm();
        var coveredWidth = request.roll().widthMm().min(across);
        var band = new Band(across, along, across.subtract(coveredWidth).divide(TWO), coveredWidth);
        var sheetSides = BigDecimal.valueOf((long) request.sheetCount() * SIDES);
        var consumed = request.roll().widthMm().multiply(along).multiply(sheetSides);
        var coveredPaper = band.paperAreaPerSheetPerSideMm2().multiply(sheetSides);

        Optional<ProductCoverage> products = Optional.empty();
        if (request.layout().isPresent()) {
            var layout = request.layout().orElseThrow();
            if (!sameSheet(sheet, layout.sheet())) {
                return invalid("layout.sheet");
            }
            long capacity = layout.capacity();
            if (request.finishedQuantity().isPresent()
                    && !hasEnoughPositions(request.finishedQuantity().getAsInt(), capacity, request.sheetCount())) {
                return invalid("finishedQuantity");
            }
            boolean originalProduct = layout.productOrientation() == AS_GIVEN;
            var product = layout.product();
            var x = new GridAxis(layout.firstProductXMm(), layout.columnStepMm(),
                    originalProduct ? product.widthMm() : product.heightMm(), layout.columns());
            var y = new GridAxis(layout.firstProductYMm(), layout.rowStepMm(),
                    originalProduct ? product.heightMm() : product.widthMm(), layout.rows());
            boolean sameFeed = request.feedOrientation() == layout.feedOrientation();
            var cross = sameFeed ? x : y;
            var feed = sameFeed ? y : x;
            if (!cross.fits(across) || !feed.fits(along)) {
                return invalid("layout");
            }
            products = Optional.of(productCoverage(request, band, cross, feed, capacity, sheetSides));
        }

        var plan = new Plan(sheet, request.feedOrientation(), request.roll(), request.sheetCount(),
                request.finishedQuantity(), band, consumed, coveredPaper, products);
        if (products.isPresent() && products.get().fullyCoveredPositionsPerSheet() < products.get().positionsPerSheet()) {
            var coverage = products.get();
            long full = coverage.fullyCoveredPositionsPerSheet();
            boolean incomplete = full == 0 || (request.finishedQuantity().isPresent()
                    && !hasEnoughPositions(request.finishedQuantity().getAsInt(), full, request.sheetCount()));
            var code = incomplete ? CalculationIssue.Code.INCOMPLETE_LAMINATION_COVERAGE
                    : CalculationIssue.Code.LAMINATION_COVERAGE_REVIEW_REQUIRED;
            return new CoverageReviewRequired(plan, issue(code, "layout", Map.of(
                    "fullyCoveredPositionsPerSheet", Long.toString(full),
                    "positionsPerSheet", Long.toString(coverage.positionsPerSheet()))));
        }
        return new Success(plan);
    }

    private static ProductCoverage productCoverage(
            Request request, Band band, GridAxis cross, GridAxis feed, long capacity, BigDecimal sheetSides) {
        var left = band.startMm();
        var right = band.endMm();
        long full = (long) cross.fullyInside(left, right) * feed.count();
        Optional<BigDecimal> area = Optional.empty();
        if (request.finishedQuantity().isPresent()) {
            int quantity = request.finishedQuantity().getAsInt();
            if (full == capacity) {
                area = Optional.of(cross.span().multiply(feed.span()).multiply(BigDecimal.valueOf((long) quantity * SIDES)));
            } else {
                var totalSpan = cross.coveredSpanBefore(right).subtract(cross.coveredSpanBefore(left));
                if (quantity % capacity == 0 && quantity / capacity == request.sheetCount()) {
                    area = Optional.of(totalSpan.multiply(feed.span()).multiply(BigDecimal.valueOf(feed.count()))
                            .multiply(sheetSides));
                } else {
                    // Overlap with one stripe is unimodal along the grid, so its minimum is at an endpoint.
                    var minimum = cross.overlapAt(0, left, right).min(cross.overlapAt(cross.count() - 1, left, right));
                    if (totalSpan.compareTo(minimum.multiply(BigDecimal.valueOf(cross.count()))) == 0) {
                        area = Optional.of(minimum.multiply(feed.span()).multiply(BigDecimal.valueOf((long) quantity * SIDES)));
                    }
                }
            }
        }
        return new ProductCoverage(capacity, full, area);
    }

    private static boolean hasEnoughPositions(int quantity, long positionsPerSheet, int sheetCount) {
        return positionsPerSheet > 0 && (quantity - 1L) / positionsPerSheet < sheetCount;
    }

    private static boolean sameSheet(LayoutInput.SheetSize first, LayoutInput.SheetSize second) {
        return first.widthMm().compareTo(second.widthMm()) == 0 && first.heightMm().compareTo(second.heightMm()) == 0;
    }

    private static InvalidInput invalid(String field) {
        return new InvalidInput(List.of(issue(CalculationIssue.Code.INVALID_VALUE, field, Map.of())));
    }

    private static CalculationIssue issue(CalculationIssue.Code code, String field, Map<String, String> parameters) {
        return new CalculationIssue(code, Optional.of(field), parameters);
    }

    private record GridAxis(BigDecimal start, BigDecimal step, BigDecimal span, int count) {
        private GridAxis {
            if (count == 1) {
                step = span;
            }
        }

        private boolean fits(BigDecimal sheetSpan) {
            return start.signum() >= 0 && step.compareTo(span) >= 0
                    && startAt(count - 1).add(span).compareTo(sheetSpan) <= 0;
        }

        private BigDecimal startAt(int index) {
            return start.add(step.multiply(BigDecimal.valueOf(index)));
        }

        private BigDecimal overlapAt(int index, BigDecimal left, BigDecimal right) {
            var position = startAt(index);
            return position.add(span).min(right).subtract(position.max(left)).max(BigDecimal.ZERO);
        }

        private int fullyInside(BigDecimal left, BigDecimal right) {
            int first = stepsBefore(left.subtract(start), RoundingMode.CEILING);
            var endDistance = right.subtract(start).subtract(span);
            int through = endDistance.signum() < 0 ? 0
                    : (int) Math.min(count, stepsBefore(endDistance, RoundingMode.FLOOR) + 1L);
            return Math.max(0, through - first);
        }

        /** Sum of product widths in the half-plane before the given coordinate. */
        private BigDecimal coveredSpanBefore(BigDecimal position) {
            int wholeSteps = stepsBefore(position.subtract(start), RoundingMode.FLOOR);
            var covered = span.multiply(BigDecimal.valueOf(wholeSteps));
            return wholeSteps == count ? covered
                    : covered.add(position.subtract(startAt(wholeSteps)).max(BigDecimal.ZERO).min(span));
        }

        private int stepsBefore(BigDecimal distance, RoundingMode rounding) {
            if (distance.signum() <= 0) {
                return 0;
            }
            if (distance.compareTo(step.multiply(BigDecimal.valueOf(count))) >= 0) {
                return count;
            }
            return distance.divide(step, 0, rounding).intValueExact();
        }
    }
}
