package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayoutEngineLaminationBandTest {
    private static final LayoutEngine CUTTING = new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0);
    private static final RollLaminationEngine LAMINATION = new RollLaminationEngine();
    private static final LayoutInput.EdgesMm ZERO_EDGES = new LayoutInput.EdgesMm(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    @ParameterizedTest
    @CsvSource({
            "330, AS_GIVEN,    6, 5, 2, 5.75, 13.5, 0,   324",
            "305, ROTATED_90,  3, 9, 3, 24.5,  8.5, 9.5, 314.5"
    })
    void laysOutSixtyBusinessCardsOnTheOriginalSheet(String rollWidth, LayoutInput.Orientation orientation,
            int columns, int rows, int sheets, String x, String y, String bandStart, String bandEnd) {
        var input = input("324", "487", "50", "90", "2.5");
        var quantity = OptionalInt.of(60);
        var request = new Cutting.Request(input, quantity);
        var result = success(CUTTING, request, rollWidth, AS_GIVEN);
        var layout = result.layout();

        assertSame(input.sheet(), layout.sheet());
        assertEquals(orientation, layout.productOrientation());
        assertEquals(AS_GIVEN, layout.feedOrientation());
        assertEquals(columns, layout.columns());
        assertEquals(rows, layout.rows());
        assertEquals((long) columns * rows, layout.capacity());
        assertEquals(OptionalInt.of(sheets), result.requiredSheets());
        assertDecimal(x, layout.firstProductXMm());
        assertDecimal(y, layout.firstProductYMm());
        assertDecimal(orientation == AS_GIVEN ? "52.5" : "92.5", layout.columnStepMm());
        assertDecimal(orientation == AS_GIVEN ? "92.5" : "52.5", layout.rowStepMm());
        assertEquals(CalculationIssue.Code.COMPATIBILITY_LAYOUT, result.warnings().get(0).code());

        var plan = assertFullyCovered(layout, rollWidth, AS_GIVEN, sheets, quantity);
        assertDecimal(bandStart, plan.band().startMm());
        assertDecimal(bandEnd, plan.band().endMm());
        if (rollWidth.equals("330")) {
            assertEquals(CUTTING.calculate(request), result);
        }
    }

    @Test
    void forcedOriginalOrientationUsesFiveColumnsOnTheNarrowRoll() {
        var input = input("324", "487", "50", "90", "2.5");
        var result = success(CUTTING, forceOriginal(input, OptionalInt.of(60)), "305", AS_GIVEN);

        assertEquals(AS_GIVEN, result.layout().productOrientation());
        assertEquals(5, result.layout().columns());
        assertEquals(5, result.layout().rows());
        assertEquals(25L, result.layout().capacity());
        assertEquals(OptionalInt.of(3), result.requiredSheets());
        assertFullyCovered(result.layout(), "305", AS_GIVEN, 3, OptionalInt.of(60));
    }

    @ParameterizedTest
    @CsvSource({"AS_GIVEN, 5, 9, 32, 8.5, 9.5, 314.5", "ROTATED_90, 6, 5, 5.75, 113.5, 91, 396"})
    void reducesTheSquareGridOnTheAxisAcrossTheLaminationFeed(LayoutInput.Orientation feed,
            int columns, int rows, String x, String y, String bandStart, String bandEnd) {
        var input = input("324", "487", "50", "50", "2.5");
        var request = new Cutting.Request(input, OptionalInt.empty());
        var unconstrained = assertInstanceOf(Cutting.Success.class, CUTTING.calculate(request)).layout();
        assertEquals(54L, unconstrained.capacity());
        assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class,
                LAMINATION.calculate(laminationRequest(unconstrained, "305", feed, 1, OptionalInt.empty())));

        var result = success(CUTTING, request, "305", feed);
        var layout = result.layout();
        assertSame(input.sheet(), layout.sheet());
        assertEquals(AS_GIVEN, layout.feedOrientation());
        assertEquals(AS_GIVEN, layout.productOrientation());
        assertEquals(columns, layout.columns());
        assertEquals(rows, layout.rows());
        assertEquals((long) columns * rows, layout.capacity());
        assertTrue(result.requiredSheets().isEmpty());
        assertDecimal(x, layout.firstProductXMm());
        assertDecimal(y, layout.firstProductYMm());
        var plan = assertFullyCovered(layout, "305", feed, 1, OptionalInt.empty());
        assertDecimal(bandStart, plan.band().startMm());
        assertDecimal(bandEnd, plan.band().endMm());
    }

    @ParameterizedTest
    @CsvSource({"312.499999999999999999, 5", "312.5, 6", "312.500000000000000001, 6"})
    void treatsTheCleanSpanBoundaryExactly(String rollWidth, int columns) {
        var input = input("324", "487", "50", "90", "2.5");
        var layout = success(CUTTING, forceOriginal(input, OptionalInt.empty()), rollWidth, AS_GIVEN).layout();
        var film = assertFullyCovered(layout, rollWidth, AS_GIVEN, 1, OptionalInt.empty());

        assertEquals(columns, layout.columns());
        assertEquals(5, layout.rows());
        if (rollWidth.equals("312.5")) {
            assertDecimal("312.5", layout.groupWidthMm());
            assertDecimal(film.band().startMm().toPlainString(), layout.firstProductXMm());
            assertDecimal(film.band().endMm().toPlainString(), layout.firstProductXMm().add(layout.groupWidthMm()));
        }
    }

    @Test
    void allowsZeroGapAndKeepsTheWholeWidthOfTheBandUsable() {
        var input = input("324", "487", "50", "90", "0");
        var result = success(CUTTING, forceOriginal(input, OptionalInt.of(31)), "300", AS_GIVEN);
        var layout = result.layout();

        assertEquals(30L, layout.capacity());
        assertDecimal("50", layout.columnStepMm());
        assertDecimal("90", layout.rowStepMm());
        assertEquals(OptionalInt.of(2), result.requiredSheets());
        var band = assertFullyCovered(layout, "300", AS_GIVEN, 2, OptionalInt.of(31)).band();
        assertDecimal("12", band.startMm());
        assertDecimal("12", layout.firstProductXMm());
    }

    @Test
    void onlyUsesOrientationsAllowedByTheRequestAndBand() {
        var input = input("324", "487", "50", "90", "2.5");
        var automatic = new Cutting.Request(input, OptionalInt.empty());
        var forcedRotation = new Cutting.Request(input, OptionalInt.empty(), Optional.of(ROTATED_90));

        assertEquals(AS_GIVEN, success(CUTTING, automatic, "75", AS_GIVEN).layout().productOrientation());
        assertDoesNotFit(CUTTING.calculateInLaminationBand(forcedRotation, decimal("75"), AS_GIVEN));
        assertDoesNotFit(CUTTING.calculateInLaminationBand(automatic, decimal("49.9999"), AS_GIVEN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.01"})
    void rejectsNonPositiveRollWidth(String width) {
        var request = new Cutting.Request(input("324", "487", "50", "90", "2.5"), OptionalInt.empty());
        var result = assertInstanceOf(Cutting.InvalidInput.class,
                CUTTING.calculateInLaminationBand(request, decimal(width), AS_GIVEN));

        assertEquals(CalculationIssue.Code.INVALID_VALUE, result.issues().get(0).code());
        assertEquals(Optional.of("rollWidthMm"), result.issues().get(0).field());
    }

    @Test
    void capsTheAxisBeforeConvertingCountsToIntegers() {
        var input = input("100000000000000000000", "20", "1", "1", "0");
        var result = success(CUTTING, forceOriginal(input, OptionalInt.of(25)), "2", AS_GIVEN);

        assertEquals(2, result.layout().columns());
        assertEquals(12, result.layout().rows());
        assertEquals(OptionalInt.of(2), result.requiredSheets());
        assertFullyCovered(result.layout(), "2", AS_GIVEN, 2, OptionalInt.of(25));
    }

    @ParameterizedTest
    @CsvSource({"2147483648,1", "4000000000,4000000000", "100000000000000000000,1"})
    void returnsTheExistingLimitErrorWhenTheConstrainedGridStillOverflows(String width, String height) {
        var engine = new LayoutEngine(new CompatibilityProfile(BigDecimal.ZERO, BigDecimal.ZERO));
        var request = forceOriginal(input(width, height, "1", "1", "0"), OptionalInt.empty());
        var result = assertInstanceOf(Cutting.InvalidInput.class,
                engine.calculateInLaminationBand(request, decimal(width), AS_GIVEN));

        assertEquals(CalculationIssue.Code.LAYOUT_LIMIT_EXCEEDED, result.issues().get(0).code());
    }

    private static Cutting.Success success(LayoutEngine engine, Cutting.Request request, String width,
                                           LayoutInput.Orientation feed) {
        return assertInstanceOf(Cutting.Success.class, engine.calculateInLaminationBand(request, decimal(width), feed));
    }

    private static RollLaminationEngine.Plan assertFullyCovered(Layout layout, String width, LayoutInput.Orientation feed,
                                                               int sheets, OptionalInt quantity) {
        var result = assertInstanceOf(RollLaminationEngine.Success.class,
                LAMINATION.calculate(laminationRequest(layout, width, feed, sheets, quantity)));
        var coverage = result.plan().products().orElseThrow();
        assertEquals(layout.capacity(), coverage.positionsPerSheet());
        assertEquals(layout.capacity(), coverage.fullyCoveredPositionsPerSheet());
        return result.plan();
    }

    private static RollLaminationEngine.Request laminationRequest(Layout layout, String width, LayoutInput.Orientation feed,
                                                                  int sheets, OptionalInt quantity) {
        var roll = new RollLaminationEngine.Roll("synthetic-roll", decimal(width), 75);
        return new RollLaminationEngine.Request(layout.sheet(), feed, roll, sheets, quantity, Optional.of(layout));
    }

    private static void assertDoesNotFit(Cutting.Result result) {
        var failure = assertInstanceOf(Cutting.Infeasible.class, result);
        assertEquals(CalculationIssue.Code.DOES_NOT_FIT, failure.issues().get(0).code());
    }

    private static Cutting.Request forceOriginal(LayoutInput input, OptionalInt quantity) {
        return new Cutting.Request(input, quantity, Optional.of(AS_GIVEN));
    }

    private static LayoutInput input(String sheetWidth, String sheetHeight, String width, String height, String gap) {
        var settings = new LayoutInput.Settings(ZERO_EDGES, ZERO_EDGES, ZERO_EDGES, decimal(gap),
                Set.of(AS_GIVEN), Set.of(AS_GIVEN, ROTATED_90));
        return new LayoutInput(new LayoutInput.SheetSize(decimal(sheetWidth), decimal(sheetHeight)),
                new LayoutInput.ProductSize(decimal(width), decimal(height)), settings);
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, decimal(expected).compareTo(actual), actual::toPlainString);
    }
}
