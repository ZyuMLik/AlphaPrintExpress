package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;

/** Calculates a regular cutting grid using an empirical compatibility profile. */
public final class LayoutEngine implements Cutting {
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal FIRST_UNREPRESENTABLE_AXIS_COUNT =
            BigDecimal.valueOf(Long.MAX_VALUE).add(BigDecimal.ONE);

    private final CompatibilityProfile profile;

    public LayoutEngine(CompatibilityProfile profile) {
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    @Override
    public Result calculate(Request request) {
        return calculate(request, Optional.empty());
    }

    /** Restricts the grid to the centered roll band. The lamination feed is relative to the physical sheet. */
    public Result calculateInLaminationBand(Request request, BigDecimal rollWidthMm,
                                            LayoutInput.Orientation laminationFeed) {
        Objects.requireNonNull(laminationFeed, "laminationFeed");
        if (Objects.requireNonNull(rollWidthMm, "rollWidthMm").signum() <= 0) {
            return new InvalidInput(List.of(issue(CalculationIssue.Code.INVALID_VALUE, "rollWidthMm")));
        }
        return calculate(request, Optional.of(new LaminationBand(rollWidthMm, laminationFeed)));
    }

    private Result calculate(Request request, Optional<LaminationBand> band) {
        if (request.quantity().isPresent() && request.quantity().getAsInt() <= 0) {
            return new InvalidInput(List.of(issue(CalculationIssue.Code.INVALID_VALUE, "quantity")));
        }

        var settings = request.layout().settings();
        var requestedOrientation = request.productOrientation();
        if (requestedOrientation.isPresent()
                && !settings.allowedProductOrientations().contains(requestedOrientation.get())) {
            return new InvalidInput(List.of(issue(CalculationIssue.Code.INVALID_VALUE, "productOrientation")));
        }
        if (!settings.allowedFeedOrientations().contains(AS_GIVEN)) {
            return new Infeasible(List.of(issue(CalculationIssue.Code.FEED_ORIENTATION_UNSUPPORTED, "feedOrientation")));
        }

        var allowed = requestedOrientation.map(Set::of).orElse(settings.allowedProductOrientations());
        try {
            var layout = findBestLayout(request.layout(), allowed, band);
            if (layout.isEmpty()) {
                return new Infeasible(List.of(issue(CalculationIssue.Code.DOES_NOT_FIT, "layout")));
            }
            var chosen = layout.get();
            var sheets = request.quantity().isPresent()
                    ? OptionalInt.of(Math.toIntExact(1 + (request.quantity().getAsInt() - 1L) / chosen.capacity()))
                    : OptionalInt.empty();
            return new Success(chosen, sheets,
                    List.of(issue(CalculationIssue.Code.COMPATIBILITY_LAYOUT, "layout")));
        } catch (ArithmeticException outOfRange) {
            return new InvalidInput(List.of(issue(CalculationIssue.Code.LAYOUT_LIMIT_EXCEEDED, "layout")));
        }
    }

    private Optional<Layout> findBestLayout(LayoutInput input, Set<LayoutInput.Orientation> allowed,
                                            Optional<LaminationBand> band) {
        var availableWidth = input.sheet().widthMm().subtract(profile.widthDeductionMm());
        var availableHeight = input.sheet().heightMm().subtract(profile.heightDeductionMm());
        var interval = input.settings().cutMarkIntervalMm();
        if (band.isPresent()) {
            var limit = band.orElseThrow();
            // The band's trim span is n * step - interval, so its pitch limit is band width + interval.
            if (limit.feedOrientation() == AS_GIVEN) {
                availableWidth = availableWidth.min(limit.rollWidthMm().min(input.sheet().widthMm()).add(interval));
            } else {
                availableHeight = availableHeight.min(limit.rollWidthMm().min(input.sheet().heightMm()).add(interval));
            }
        }
        Grid best = null;
        // Visit the original orientation first and replace it only for a strict gain.
        for (var orientation : List.of(AS_GIVEN, ROTATED_90)) {
            if (!allowed.contains(orientation)) {
                continue;
            }
            var width = orientation == AS_GIVEN ? input.product().widthMm() : input.product().heightMm();
            var height = orientation == AS_GIVEN ? input.product().heightMm() : input.product().widthMm();
            var columnStep = width.add(interval);
            var rowStep = height.add(interval);
            if (availableWidth.compareTo(columnStep) < 0 || availableHeight.compareTo(rowStep) < 0) {
                continue;
            }
            long columns = axisCount(availableWidth, columnStep);
            long rows = axisCount(availableHeight, rowStep);
            long capacity = Math.multiplyExact(columns, rows);
            if (best == null || capacity > best.capacity()) {
                best = new Grid(orientation, width, height, columnStep, rowStep, columns, rows, capacity);
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        int columns = Math.toIntExact(best.columns());
        int rows = Math.toIntExact(best.rows());
        var groupWidth = Layout.groupSpanMm(best.productWidth(), best.columnStep(), columns);
        var groupHeight = Layout.groupSpanMm(best.productHeight(), best.rowStep(), rows);
        // The band and the sheet have the same center, so both layouts use physical sheet coordinates.
        var x = input.sheet().widthMm().subtract(groupWidth).divide(TWO);
        var y = input.sheet().heightMm().subtract(groupHeight).divide(TWO);
        return Optional.of(new Layout(input.sheet(), input.product(), AS_GIVEN, best.orientation(), x, y,
                best.columnStep(), best.rowStep(), columns, rows));
    }

    private static long axisCount(BigDecimal available, BigDecimal step) {
        if (available.compareTo(step.multiply(FIRST_UNREPRESENTABLE_AXIS_COUNT)) >= 0) {
            throw new ArithmeticException("Axis count exceeds long representation");
        }
        return available.divide(step, 0, RoundingMode.DOWN).longValueExact();
    }

    private static CalculationIssue issue(CalculationIssue.Code code, String field) {
        return new CalculationIssue(code, Optional.of(field), Map.of());
    }

    private record LaminationBand(BigDecimal rollWidthMm, LayoutInput.Orientation feedOrientation) {}

    private record Grid(LayoutInput.Orientation orientation, BigDecimal productWidth, BigDecimal productHeight,
                        BigDecimal columnStep, BigDecimal rowStep, long columns, long rows, long capacity) {}
}
