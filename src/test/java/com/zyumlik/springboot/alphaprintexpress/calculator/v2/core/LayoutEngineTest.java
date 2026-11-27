package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayoutEngineTest {
    private static final Cutting CUTTING = new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0);
    private static final LayoutInput.EdgesMm ZERO_EDGES = edges("0");
    private static final Set<LayoutInput.Orientation> BOTH = Set.of(AS_GIVEN, ROTATED_90);

    @ParameterizedTest
    @CsvSource({
            "320, 450, 3,   24",
            "320, 450, 2.5, 24",
            "324, 470, 3,   24",
            "324, 470, 2.5, 30",
            "324, 487, 3,   27",
            "324, 487, 2.5, 30"
    })
    void matchesProductionCapacityWithoutAQuantityOrPrices(String width, String height, String interval, long expected) {
        var result = success(CUTTING, new Cutting.Request(input(width, height, "50", "90", interval), OptionalInt.empty()));

        assertEquals(expected, result.layout().capacity());
        assertTrue(result.requiredSheets().isEmpty());
        assertEquals(CalculationIssue.Code.COMPATIBILITY_LAYOUT, result.warnings().get(0).code());
    }

    @Test
    void describesTheCenteredRotatedGridOnTheOriginalSheet() {
        var input = input("324", "487", "50", "90", "3");
        var layout = success(CUTTING, new Cutting.Request(input, OptionalInt.empty())).layout();

        assertEquals(input.sheet(), layout.sheet());
        assertEquals(input.product(), layout.product());
        assertEquals(AS_GIVEN, layout.feedOrientation());
        assertEquals(ROTATED_90, layout.productOrientation());
        assertEquals(3, layout.columns());
        assertEquals(9, layout.rows());
        assertDecimal("93", layout.columnStepMm());
        assertDecimal("53", layout.rowStepMm());
        assertDecimal("276", layout.groupWidthMm());
        assertDecimal("474", layout.groupHeightMm());
        assertDecimal("24", layout.firstProductXMm());
        assertDecimal("6.5", layout.firstProductYMm());
    }

    @Test
    void retainsOriginalOnATieAndAllowsEitherExplicitOrientation() {
        var tie = input("100", "100", "40", "20", "0");
        assertEquals(AS_GIVEN, success(CUTTING, new Cutting.Request(tie, OptionalInt.empty())).layout().productOrientation());
        assertEquals(ROTATED_90, success(CUTTING, force(tie, ROTATED_90)).layout().productOrientation());

        var cards = input("324", "487", "50", "90", "3");
        var original = success(CUTTING, force(cards, AS_GIVEN)).layout();
        assertEquals(AS_GIVEN, original.productOrientation());
        assertEquals(25L, original.capacity());
    }

    @Test
    void forcingAnOrientationStillRequiresGeometryAndProfilePermission() {
        var input = input("100", "45", "20", "50", "0");
        assertEquals(ROTATED_90, success(CUTTING, new Cutting.Request(input, OptionalInt.empty())).layout().productOrientation());
        var impossible = assertInstanceOf(Cutting.Infeasible.class, CUTTING.calculate(force(input, AS_GIVEN)));
        assertEquals(CalculationIssue.Code.DOES_NOT_FIT, impossible.issues().get(0).code());

        var restricted = new LayoutInput(input.sheet(), input.product(),
                settings("0", ZERO_EDGES, Set.of(AS_GIVEN), Set.of(ROTATED_90)));
        var invalid = assertInstanceOf(Cutting.InvalidInput.class, CUTTING.calculate(force(restricted, AS_GIVEN)));
        assertEquals(Optional.of("productOrientation"), invalid.issues().get(0).field());
    }

    @Test
    void aProfileThatDisallowsOriginalFeedDoesNotRotateTheSheetAutomatically() {
        var input = input("100", "45", "20", "50", "0");
        var rotatedFeedOnly = new LayoutInput(input.sheet(), input.product(),
                settings("0", ZERO_EDGES, Set.of(ROTATED_90), BOTH));

        var result = assertInstanceOf(Cutting.Infeasible.class,
                CUTTING.calculate(new Cutting.Request(rotatedFeedOnly, OptionalInt.empty())));
        assertEquals(CalculationIssue.Code.FEED_ORIENTATION_UNSUPPORTED, result.issues().get(0).code());
    }

    @ParameterizedTest
    @CsvSource({"50, 2", "51, 3", "59, 3"})
    void roundsSheetCountUpAtCapacity25(int quantity, int sheets) {
        var result = success(CUTTING, new Cutting.Request(input("57.5", "57.5", "10", "10", "0"), OptionalInt.of(quantity)));
        assertEquals(25L, result.layout().capacity());
        assertEquals(OptionalInt.of(sheets), result.requiredSheets());
    }

    @ParameterizedTest
    @CsvSource({"1, 1, 29", "30, 1, 0", "31, 2, 29", "1000, 34, 20"})
    void derivesSheetsAndSparePlacesAtCapacity30(int quantity, int sheets, long sparePlaces) {
        var result = success(CUTTING, new Cutting.Request(input("324", "487", "50", "90", "2.5"), OptionalInt.of(quantity)));
        assertEquals(30L, result.layout().capacity());
        assertEquals(OptionalInt.of(sheets), result.requiredSheets());
        assertEquals(sparePlaces, result.requiredSheets().getAsInt() * result.layout().capacity() - quantity);
    }

    @ParameterizedTest
    @CsvSource({"30, 1", "32.499999999999999999, 1", "32.5, 2", "32.500000000000000001, 2"})
    void keepsTheCompatibilityGapAndUsesTheExactDecimalBoundary(String width, int columns) {
        var layout = success(CUTTING, force(input(width, "20", "10", "10", "2.5"), AS_GIVEN)).layout();
        assertEquals(columns, layout.columns());
        assertEquals(1, layout.rows());
        assertTrue(layout.groupWidthMm().compareTo(decimal(width).subtract(decimal("7.5")).subtract(decimal("2.5"))) <= 0);
    }

    @Test
    void usesConfiguredAxisDeductionsExactlyOnceWithoutTreatingFourEdgeValuesAsExtraDeductions() {
        var engine = new LayoutEngine(new CompatibilityProfile(decimal("1"), decimal("5")));
        var base = input("31", "31", "10", "10", "0");
        var withEdgeSettings = new LayoutInput(base.sheet(), base.product(), settings("0", edges("8"), Set.of(AS_GIVEN), BOTH));
        var layout = success(engine, new Cutting.Request(withEdgeSettings, OptionalInt.empty())).layout();
        assertEquals(3, layout.columns());
        assertEquals(2, layout.rows());
        assertDecimal("0.5", layout.firstProductXMm());
        assertDecimal("5.5", layout.firstProductYMm());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveExplicitRunsInCuttingAndPricing(int quantity) {
        var input = input("324", "487", "50", "90", "3");
        var invalid = assertInstanceOf(Cutting.InvalidInput.class,
                CUTTING.calculate(new Cutting.Request(input, OptionalInt.of(quantity))));
        assertEquals(Optional.of("quantity"), invalid.issues().get(0).field());

        var rate = new TariffContext.Rate("paper", BigDecimal.ONE);
        var tariffs = new TariffContext(TariffContext.Type.STANDARD, rate, Map.of(), List.of(), Map.of());
        assertThrows(IllegalArgumentException.class, () -> new Pricing.Request(input, quantity, new Pricing.Paper("paper", 300),
                Pricing.Chroma.COLOR_ONE_SIDE, new Pricing.NoLamination(), Map.of(), tariffs,
                Optional.empty(), Optional.empty()));
    }

    @Test
    void validatesDimensionsAndGeometricParametersAtTheModelBoundary() {
        assertThrows(IllegalArgumentException.class, () -> input("0", "10", "1", "1", "0"));
        assertThrows(IllegalArgumentException.class, () -> input("10", "10", "-1", "1", "0"));
        assertThrows(IllegalArgumentException.class, () -> input("10", "10", "1", "1", "-0.1"));
        assertThrows(IllegalArgumentException.class, () -> new CompatibilityProfile(decimal("-1"), BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new CompatibilityProfile(BigDecimal.ZERO, decimal("-1")));
    }

    @Test
    void returnsInfeasibleForAnExhaustedAxisEvenWithAnExplicitRun() {
        var request = new Cutting.Request(input("7", "487", "1", "1", "0"), OptionalInt.of(30));
        var result = assertInstanceOf(Cutting.Infeasible.class, CUTTING.calculate(request));
        assertEquals(CalculationIssue.Code.DOES_NOT_FIT, result.issues().get(0).code());
    }

    @Test
    void preservesCapacityBeyondIntAndCanChooseARepresentableWinner() {
        var engine = new LayoutEngine(new CompatibilityProfile(BigDecimal.ZERO, BigDecimal.ZERO));
        var request = new Cutting.Request(input("3000000000", "3", "1", "2", "0"), OptionalInt.of(Integer.MAX_VALUE));
        var result = success(engine, request);
        assertEquals(ROTATED_90, result.layout().productOrientation());
        assertEquals(4_500_000_000L, result.layout().capacity());
        assertEquals(OptionalInt.of(1), result.requiredSheets());
    }

    @Test
    void calculatesTheLargestIntRunWithoutCeilingDivisionOverflow() {
        var result = success(CUTTING, new Cutting.Request(input("8.5", "8.5", "1", "1", "0"),
                OptionalInt.of(Integer.MAX_VALUE)));
        assertEquals(1L, result.layout().capacity());
        assertEquals(OptionalInt.of(Integer.MAX_VALUE), result.requiredSheets());
    }

    @ParameterizedTest
    @CsvSource({"2147483648, 1", "4000000000, 4000000000", "100000000000000000000, 1"})
    void reportsUnrepresentableGridsWithoutTruncation(String width, String height) {
        var engine = new LayoutEngine(new CompatibilityProfile(BigDecimal.ZERO, BigDecimal.ZERO));
        var result = assertInstanceOf(Cutting.InvalidInput.class,
                engine.calculate(force(input(width, height, "1", "1", "0"), AS_GIVEN)));
        assertEquals(CalculationIssue.Code.LAYOUT_LIMIT_EXCEEDED, result.issues().get(0).code());
    }

    private static Cutting.Success success(Cutting engine, Cutting.Request request) {
        return assertInstanceOf(Cutting.Success.class, engine.calculate(request));
    }

    private static Cutting.Request force(LayoutInput input, LayoutInput.Orientation orientation) {
        return new Cutting.Request(input, OptionalInt.empty(), Optional.of(orientation));
    }

    private static LayoutInput input(String sheetWidth, String sheetHeight, String width, String height, String gap) {
        return new LayoutInput(new LayoutInput.SheetSize(decimal(sheetWidth), decimal(sheetHeight)),
                new LayoutInput.ProductSize(decimal(width), decimal(height)),
                settings(gap, ZERO_EDGES, Set.of(AS_GIVEN), BOTH));
    }

    private static LayoutInput.Settings settings(String interval, LayoutInput.EdgesMm edges,
                                                  Set<LayoutInput.Orientation> feed,
                                                  Set<LayoutInput.Orientation> product) {
        return new LayoutInput.Settings(edges, edges, edges, decimal(interval), feed, product);
    }

    private static LayoutInput.EdgesMm edges(String value) {
        var mm = decimal(value);
        return new LayoutInput.EdgesMm(mm, mm, mm, mm);
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, decimal(expected).compareTo(actual), actual::toPlainString);
    }
}
