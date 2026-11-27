package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RollLaminationEngineTest {
    private static final RollLaminationEngine ENGINE = new RollLaminationEngine();
    private static final Cutting CUTTING = new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0);
    private static final LayoutInput.SheetSize SRA3 = sheet("324", "487");

    @ParameterizedTest
    @CsvSource({
            "305, 9.5, 314.5, 305, 148535, 297070, 297070",
            "324, 0,   324,   324, 157788, 315576, 315576",
            "330, 0,   324,   324, 157788, 321420, 315576"
    })
    void distinguishesRollConsumptionFromPaperCoverage(
            String rollWidth, String start, String end, String coveredWidth, String perSide,
            String consumed, String covered) {
        var plan = success(new RollLaminationEngine.Request(SRA3, AS_GIVEN, roll(rollWidth, 125), 1,
                OptionalInt.empty(), Optional.empty()));

        assertSame(SRA3, plan.sheet());
        assertDecimal("324", plan.band().sheetAcrossMm());
        assertDecimal("487", plan.band().feedLengthMm());
        assertDecimal(start, plan.band().startMm());
        assertDecimal(start, plan.band().sheetAcrossMm().subtract(plan.band().endMm()));
        assertDecimal(end, plan.band().endMm());
        assertDecimal(rollWidth, plan.roll().widthMm());
        assertDecimal(coveredWidth, plan.band().widthMm());
        assertDecimal(perSide, plan.band().paperAreaPerSheetPerSideMm2());
        assertEquals(2, plan.sides());
        assertDecimal(consumed, plan.filmConsumedBothSidesMm2());
        assertDecimal(covered, plan.paperCoveredBothSidesMm2());
        assertTrue(plan.products().isEmpty());
    }

    @Test
    void sidewaysFeedSwapsAcrossAndAlongWithoutChangingThePhysicalSheet() {
        var plan = success(new RollLaminationEngine.Request(SRA3, ROTATED_90, roll("305", 250), 3,
                OptionalInt.of(59), Optional.empty()));

        assertEquals(ROTATED_90, plan.feedOrientation());
        assertSame(SRA3, plan.sheet());
        assertDecimal("487", plan.band().sheetAcrossMm());
        assertDecimal("324", plan.band().feedLengthMm());
        assertDecimal("91", plan.band().startMm());
        assertDecimal("396", plan.band().endMm());
        assertEquals(3, plan.sheetCount());
        assertEquals(OptionalInt.of(59), plan.finishedQuantity());
        assertDecimal("592920", plan.filmConsumedBothSidesMm2());
        assertDecimal("592920", plan.paperCoveredBothSidesMm2());
        assertEquals("film-test", plan.roll().materialKey());
        assertEquals(250, plan.roll().thicknessMicrons());
    }

    @ParameterizedTest
    @CsvSource({"320,450,3,24", "324,470,3,24", "324,487,3,27",
            "320,450,2.5,24", "324,470,2.5,30", "324,487,2.5,30"})
    void integratesWithAllSixUnchangedCuttingCapacities(String width, String height, String gap, int capacity) {
        var sheet = sheet(width, height);
        var cutting = cut(CUTTING, sheet, "50", "90", gap, capacity);
        var result = ENGINE.calculate(order(cutting, AS_GIVEN, capacity));
        var plan = result instanceof RollLaminationEngine.Success success ? success.plan()
                : assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class, result).plan();

        assertEquals(capacity, cutting.layout().capacity());
        assertEquals(capacity, plan.products().orElseThrow().positionsPerSheet());
        assertEquals(1, plan.sheetCount());
        assertEquals(sheet, plan.sheet());
    }

    @Test
    void fullyCoveredCuttingGridCanMeasureFinishedCoverageForAPartialLastSheet() {
        var cutting = cut(CUTTING, SRA3, "50", "90", "3", 59);
        var plan = success(order(cutting, AS_GIVEN, 59));
        var products = plan.products().orElseThrow();

        assertEquals(27, products.fullyCoveredPositionsPerSheet());
        assertEquals(3, plan.sheetCount());
        assertDecimal("891210", plan.filmConsumedBothSidesMm2());
        assertDecimal("531000", products.finishedAreaBothSidesMm2().orElseThrow());
    }

    @Test
    void fullSheetsExposeTheExactPartialCoverageOfOuterProducts() {
        var cutting = cut(CUTTING, SRA3, "50", "90", "2.5", 60);
        var result = assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class,
                ENGINE.calculate(order(cutting, AS_GIVEN, 60)));
        var products = result.plan().products().orElseThrow();

        assertEquals(CalculationIssue.Code.INCOMPLETE_LAMINATION_COVERAGE, result.warning().code());
        assertEquals("20", result.warning().parameters().get("fullyCoveredPositionsPerSheet"));
        assertEquals(30, cutting.layout().capacity());
        assertDecimal("312.5", cutting.layout().groupWidthMm());
        assertEquals(2, result.plan().sheetCount());
        assertEquals(20, products.fullyCoveredPositionsPerSheet());
        assertDecimal("526500", products.finishedAreaBothSidesMm2().orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({"15,LAMINATION_COVERAGE_REVIEW_REQUIRED", "29,INCOMPLETE_LAMINATION_COVERAGE"})
    void partialFillDoesNotAssumePositions(int quantity, CalculationIssue.Code code) {
        var cutting = cut(CUTTING, SRA3, "50", "90", "2.5", quantity);
        var result = assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class,
                ENGINE.calculate(order(cutting, AS_GIVEN, quantity)));

        assertEquals(code, result.warning().code());
        assertTrue(result.plan().products().orElseThrow().finishedAreaBothSidesMm2().isEmpty());
    }

    @Test
    void uniformPartialCoverageIsKnownRegardlessOfWhichPositionIsUsed() {
        var engine = new LayoutEngine(new CompatibilityProfile(BigDecimal.ZERO, BigDecimal.ZERO));
        var cutting = cut(engine, sheet("20", "50"), "20", "20", "0", 1);
        var request = new RollLaminationEngine.Request(cutting.layout().sheet(), AS_GIVEN, roll("10", 250),
                1, OptionalInt.of(1), Optional.of(cutting.layout()));
        var result = assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class, ENGINE.calculate(request));

        assertEquals(CalculationIssue.Code.INCOMPLETE_LAMINATION_COVERAGE, result.warning().code());
        assertDecimal("400", result.plan().products().orElseThrow().finishedAreaBothSidesMm2().orElseThrow());
    }

    @Test
    void sidewaysLaminationChecksTheOtherAxisOfTheExistingCuttingGrid() {
        var cutting = cut(CUTTING, SRA3, "50", "90", "3", 27);
        var result = assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class,
                ENGINE.calculate(order(cutting, ROTATED_90, 27)));
        var products = result.plan().products().orElseThrow();
        assertEquals(15, products.fullyCoveredPositionsPerSheet());
        assertDecimal("154980", products.finishedAreaBothSidesMm2().orElseThrow());
    }

    @Test
    void aGridAlreadyExpressedInRotatedFeedCoordinatesUsesItsXAxisForTheSameFeed() {
        var layout = new Layout(SRA3, new LayoutInput.ProductSize(decimal("10"), decimal("20")),
                ROTATED_90, AS_GIVEN, decimal("92"), decimal("0"), decimal("10"), BigDecimal.ZERO, 2, 1);
        var plan = success(new RollLaminationEngine.Request(SRA3, ROTATED_90, roll("305", 125), 1,
                OptionalInt.of(2), Optional.of(layout)));

        assertEquals(2, plan.products().orElseThrow().fullyCoveredPositionsPerSheet());
        assertDecimal("800", plan.products().orElseThrow().finishedAreaBothSidesMm2().orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({"AS_GIVEN,1", "AS_GIVEN,13", "AS_GIVEN,32", "ROTATED_90,1", "ROTATED_90,9", "ROTATED_90,28"})
    void compactCoverageMatchesIndividualIntersections(LayoutInput.Orientation feed, String width) {
        var sheet = sheet("33", "28");
        var layout = new Layout(sheet, new LayoutInput.ProductSize(decimal("4"), decimal("3")), AS_GIVEN, AS_GIVEN,
                decimal("1.5"), decimal("2"), decimal("6"), decimal("5"), 5, 4);
        var request = new RollLaminationEngine.Request(sheet, feed, roll(width, 125), 1,
                OptionalInt.of(20), Optional.of(layout));
        var result = ENGINE.calculate(request);
        var plan = result instanceof RollLaminationEngine.Success success ? success.plan()
                : assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class, result).plan();
        var expectedArea = BigDecimal.ZERO;
        long expectedFull = 0;
        for (int column = 0; column < layout.columns(); column++) {
            for (int row = 0; row < layout.rows(); row++) {
                boolean original = feed == AS_GIVEN;
                var start = original ? decimal("1.5").add(BigDecimal.valueOf(6L * column))
                        : BigDecimal.valueOf(2L + 5L * row);
                var span = BigDecimal.valueOf(original ? 4 : 3);
                var overlap = start.add(span).min(plan.band().endMm())
                        .subtract(start.max(plan.band().startMm())).max(BigDecimal.ZERO);
                expectedArea = expectedArea.add(overlap.multiply(BigDecimal.valueOf(original ? 6 : 8)));
                if (overlap.compareTo(span) == 0) {
                    expectedFull++;
                }
            }
        }
        var coverage = plan.products().orElseThrow();
        assertEquals(expectedFull, coverage.fullyCoveredPositionsPerSheet());
        assertEquals(0, expectedArea.compareTo(coverage.finishedAreaBothSidesMm2().orElseThrow()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveDimensionsThicknessAndCounts(int value) {
        assertThrows(IllegalArgumentException.class, () -> sheet(Integer.toString(value), "487"));
        assertThrows(IllegalArgumentException.class, () -> sheet("324", Integer.toString(value)));
        assertInvalid("sheetCount", new RollLaminationEngine.Request(SRA3, AS_GIVEN, roll("305", 125), value,
                OptionalInt.empty(), Optional.empty()));
        assertInvalid("finishedQuantity", new RollLaminationEngine.Request(SRA3, AS_GIVEN, roll("305", 125), 1,
                OptionalInt.of(value), Optional.empty()));
        assertInvalid("roll.thicknessMicrons", new RollLaminationEngine.Request(SRA3, AS_GIVEN, roll("305", value), 1,
                OptionalInt.empty(), Optional.empty()));
        assertInvalid("roll.widthMm", new RollLaminationEngine.Request(SRA3, AS_GIVEN, roll(Integer.toString(value), 125),
                1, OptionalInt.empty(), Optional.empty()));
    }

    @Test
    void rejectsAnUnidentifiedFilmOrAnIncompatibleCuttingGrid() {
        assertInvalid("roll.materialKey", new RollLaminationEngine.Request(SRA3, AS_GIVEN,
                new RollLaminationEngine.Roll(" ", decimal("305"), 125), 1, OptionalInt.empty(), Optional.empty()));
        var cutting = cut(CUTTING, SRA3, "50", "90", "2.5", 30);
        assertInvalid("finishedQuantity", order(cutting, AS_GIVEN, 31));
        assertInvalid("layout.sheet", new RollLaminationEngine.Request(sheet("320", "450"), AS_GIVEN, roll("305", 125),
                1, OptionalInt.of(30), Optional.of(cutting.layout())));
        var overlapping = new Layout(SRA3, cutting.layout().product(), AS_GIVEN, AS_GIVEN,
                BigDecimal.ZERO, BigDecimal.ZERO, decimal("49.99"), BigDecimal.ZERO, 2, 1);
        assertInvalid("layout", new RollLaminationEngine.Request(SRA3, AS_GIVEN, roll("305", 125), 1,
                OptionalInt.of(2), Optional.of(overlapping)));
    }

    @Test
    void handlesLargeDenominatorsAndAreasWithoutIntegerOverflow() {
        var sheet = sheet("3000000000", "3000000000");
        var product = new LayoutInput.ProductSize(BigDecimal.ONE, BigDecimal.ONE);
        var layout = new Layout(sheet, product, AS_GIVEN, AS_GIVEN, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
                BigDecimal.ONE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        var plan = success(new RollLaminationEngine.Request(sheet, AS_GIVEN, roll("3000000000", 250),
                Integer.MAX_VALUE, OptionalInt.of(Integer.MAX_VALUE), Optional.of(layout)));

        assertEquals((long) Integer.MAX_VALUE * Integer.MAX_VALUE, plan.products().orElseThrow().positionsPerSheet());
        assertDecimal("4294967294", plan.products().orElseThrow().finishedAreaBothSidesMm2().orElseThrow());
        assertDecimal("38654705646000000000000000000", plan.filmConsumedBothSidesMm2());
    }

    @Test
    void rejectsUnrepresentableDecimalAreaWithATypedDiagnostic() {
        var tiny = new BigDecimal(BigInteger.ONE, Integer.MAX_VALUE);
        var request = new RollLaminationEngine.Request(new LayoutInput.SheetSize(tiny, tiny), AS_GIVEN,
                new RollLaminationEngine.Roll("film-test", tiny, 125), 1, OptionalInt.empty(), Optional.empty());
        var invalid = assertInstanceOf(RollLaminationEngine.InvalidInput.class, ENGINE.calculate(request));
        assertEquals(CalculationIssue.Code.LAMINATION_LIMIT_EXCEEDED, invalid.issues().get(0).code());
    }

    private static RollLaminationEngine.Plan success(RollLaminationEngine.Request request) {
        return assertInstanceOf(RollLaminationEngine.Success.class, ENGINE.calculate(request)).plan();
    }

    private static void assertInvalid(String field, RollLaminationEngine.Request request) {
        var invalid = assertInstanceOf(RollLaminationEngine.InvalidInput.class, ENGINE.calculate(request));
        assertEquals(CalculationIssue.Code.INVALID_VALUE, invalid.issues().get(0).code());
        assertEquals(Optional.of(field), invalid.issues().get(0).field());
    }

    private static RollLaminationEngine.Request order(Cutting.Success cutting, LayoutInput.Orientation feed, int quantity) {
        return new RollLaminationEngine.Request(cutting.layout().sheet(), feed, roll("305", 125),
                cutting.requiredSheets().orElseThrow(), OptionalInt.of(quantity), Optional.of(cutting.layout()));
    }

    private static Cutting.Success cut(Cutting engine, LayoutInput.SheetSize sheet, String width, String height,
                                       String gap, int quantity) {
        var zero = new LayoutInput.EdgesMm(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        var input = new LayoutInput(sheet, new LayoutInput.ProductSize(decimal(width), decimal(height)),
                new LayoutInput.Settings(zero, zero, zero, decimal(gap), Set.of(AS_GIVEN), Set.of(AS_GIVEN, ROTATED_90)));
        return assertInstanceOf(Cutting.Success.class, engine.calculate(new Cutting.Request(input, OptionalInt.of(quantity))));
    }

    private static RollLaminationEngine.Roll roll(String width, int thickness) {
        return new RollLaminationEngine.Roll("film-test", decimal(width), thickness);
    }

    private static LayoutInput.SheetSize sheet(String width, String height) {
        return new LayoutInput.SheetSize(decimal(width), decimal(height));
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, decimal(expected).compareTo(actual), actual::toPlainString);
    }
}
