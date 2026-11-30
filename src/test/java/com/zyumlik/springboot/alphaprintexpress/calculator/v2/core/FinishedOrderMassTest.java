package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_LAMINATE_SPECIFICATION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_PAPER_DENSITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.POUCH_MASS_UNSUPPORTED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.ESTIMATED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FinishedOrderMassTest {
    private static final FinishedOrderMass ENGINE = new FinishedOrderMass();
    private static final LayoutInput.ProductSize PRODUCT = new LayoutInput.ProductSize(decimal("50"), decimal("90"));

    @Test
    void publicCalculationTypeHasOnlyTheTwoComponentConstructorAndNoAlternativeFactories() {
        Class<FinishedOrderMass.Calculated> type = FinishedOrderMass.Calculated.class;
        var constructors = type.getConstructors();
        assertEquals(1, constructors.length);
        assertArrayEquals(new Class<?>[]{FinishedOrderMass.ApplicableMeasurement.class,
                FinishedOrderMass.Measurement.class}, constructors[0].getParameterTypes());
        assertTrue(Modifier.isFinal(type.getModifiers()));
        assertFalse(Arrays.stream(type.getMethods()).anyMatch(method -> Modifier.isStatic(method.getModifiers())
                && FinishedOrderMass.Result.class.isAssignableFrom(method.getReturnType())));
    }

    @Test
    void publicConstructorRejectsPaperDensityAsALaminateDiagnostic() {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var missingPaper = new FinishedOrderMass.DataUnavailable(MISSING_PAPER_DENSITY);

        assertThrows(IllegalArgumentException.class, () -> new FinishedOrderMass.Calculated(paper, missingPaper));
    }

    @ParameterizedTest
    @EnumSource(value = FinishedOrderMass.UnavailableReason.class, names = "MISSING_PAPER_DENSITY",
            mode = EnumSource.Mode.EXCLUDE)
    void publicConstructorRejectsLaminateDiagnosticsForPaper(FinishedOrderMass.UnavailableReason reason) {
        var missingLaminate = new FinishedOrderMass.DataUnavailable(reason);

        assertThrows(IllegalArgumentException.class,
                () -> new FinishedOrderMass.Calculated(missingLaminate, new FinishedOrderMass.NotApplicable()));
    }

    @Test
    void aggregateDiagnosticsCannotBeReusedAsAComponentMeasurement() {
        var missingPaper = new FinishedOrderMass.DataUnavailable(MISSING_PAPER_DENSITY);
        var missingFilm = new FinishedOrderMass.DataUnavailable(List.of(MISSING_LAMINATE_SPECIFICATION,
                MISSING_AREAL_DENSITY));
        var combined = new FinishedOrderMass.Calculated(missingPaper, missingFilm);
        assertSame(missingPaper, combined.paper());
        assertSame(missingFilm, combined.laminate());
        assertEquals(new FinishedOrderMass.DataUnavailable(List.of(MISSING_PAPER_DENSITY,
                MISSING_LAMINATE_SPECIFICATION, MISSING_AREAL_DENSITY)), combined.total());

        assertThrows(IllegalArgumentException.class,
                () -> new FinishedOrderMass.Calculated(combined.total(), missingFilm));
        assertThrows(IllegalArgumentException.class,
                () -> new FinishedOrderMass.Calculated(missingPaper, combined.total()));
    }

    @ParameterizedTest
    @EnumSource(LaminateSpecification.DensityStatus.class)
    void publicConstructorPreservesPaperOnlyTotalAndItsStatus(LaminateSpecification.DensityStatus status) {
        var paper = new FinishedOrderMass.Available(decimal("81"), status);
        var result = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.NotApplicable());
        assertSame(paper, result.total());
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED,CONFIRMED,CONFIRMED", "CONFIRMED,ESTIMATED,ESTIMATED",
            "ESTIMATED,CONFIRMED,ESTIMATED", "ESTIMATED,ESTIMATED,ESTIMATED"})
    void publicConstructorAddsBothMassesAndUsesTheLeastCertainStatus(
            LaminateSpecification.DensityStatus paperStatus, LaminateSpecification.DensityStatus filmStatus,
            LaminateSpecification.DensityStatus totalStatus) {
        var result = new FinishedOrderMass.Calculated(new FinishedOrderMass.Available(decimal("81"), paperStatus),
                new FinishedOrderMass.Available(decimal("19.17"), filmStatus));
        assertAvailable("100.17", totalStatus, result.total());
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED,MISSING_AREAL_DENSITY", "ESTIMATED,MISSING_AREAL_DENSITY",
            "CONFIRMED,POUCH_MASS_UNSUPPORTED"})
    void publicConstructorKeepsTheTotalUnavailableIfTheLaminateMassIsMissing(
            LaminateSpecification.DensityStatus paperStatus, FinishedOrderMass.UnavailableReason reason) {
        var unavailable = new FinishedOrderMass.DataUnavailable(reason);
        var result = new FinishedOrderMass.Calculated(new FinishedOrderMass.Available(decimal("81"), paperStatus),
                unavailable);
        assertSame(unavailable, result.total());
    }

    @Test
    void publicConstructorPreservesBothDiagnosticsAndKeepsKnownLaminateIndependent() {
        var paper = new FinishedOrderMass.DataUnavailable(MISSING_PAPER_DENSITY);
        var film = new FinishedOrderMass.Available(decimal("19.17"), CONFIRMED);
        assertSame(paper, new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.NotApplicable()).total());
        var withKnownFilm = new FinishedOrderMass.Calculated(paper, film);
        assertSame(film, withKnownFilm.laminate());
        assertSame(paper, withKnownFilm.total());
        for (var reason : List.of(MISSING_AREAL_DENSITY, POUCH_MASS_UNSUPPORTED)) {
            var bothMissing = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.DataUnavailable(reason));
            assertEquals(new FinishedOrderMass.DataUnavailable(List.of(MISSING_PAPER_DENSITY, reason)), bothMissing.total());
        }
    }

    @Test
    void missingPaperDensityCanBePassedToTheCalculatorWithoutHidingOtherUnknowns() {
        var request = new FinishedOrderMass.Request(decimal("50"), decimal("90"), 60, Optional.empty(),
                new FinishedOrderMass.PouchLamination());
        var result = assertInstanceOf(FinishedOrderMass.Calculated.class, ENGINE.calculate(request));
        assertEquals(new FinishedOrderMass.DataUnavailable(MISSING_PAPER_DENSITY), result.paper());
        assertEquals(new FinishedOrderMass.DataUnavailable(POUCH_MASS_UNSUPPORTED), result.laminate());
        assertEquals(new FinishedOrderMass.DataUnavailable(List.of(MISSING_PAPER_DENSITY, POUCH_MASS_UNSUPPORTED)),
                result.total());
    }

    @Test
    void calculatorPropagatesAnEstimatedPaperDensity() {
        var request = new FinishedOrderMass.Request(decimal("50"), decimal("90"), 60,
                Optional.of(new FinishedOrderMass.PaperDensity(decimal("300"), ESTIMATED)), roll("35.5", CONFIRMED));
        var result = assertInstanceOf(FinishedOrderMass.Calculated.class, ENGINE.calculate(request));
        assertAvailable("81", ESTIMATED, result.paper());
        assertAvailable("19.17", CONFIRMED, result.laminate());
        assertAvailable("100.17", ESTIMATED, result.total());
    }

    @ParameterizedTest
    @CsvSource({"1,1.35,0.3195,1.6695", "60,81,19.17,100.17", "1000,1350,319.5,1669.5"})
    void calculatesBothLayersAndTheFinishedOrderAtDifferentQuantities(int quantity, String paper,
                                                                     String film, String total) {
        var result = calculate(PRODUCT, quantity, "300", roll("35.5", CONFIRMED));

        assertAvailable(paper, CONFIRMED, result.paper());
        assertAvailable(film, CONFIRMED, result.laminate());
        assertAvailable(total, CONFIRMED, result.total());
    }

    @ParameterizedTest
    @CsvSource({"150,35.5,40.5,19.17,59.67", "300,50,81,27,108"})
    void adjustsEachComponentIndependently(String paperDensity, String laminateDensity, String paper,
                                           String film, String total) {
        var result = calculate(PRODUCT, 60, paperDensity, roll(laminateDensity, CONFIRMED));
        assertAvailable(paper, CONFIRMED, result.paper());
        assertAvailable(film, CONFIRMED, result.laminate());
        assertAvailable(total, CONFIRMED, result.total());
    }

    @ParameterizedTest
    @EnumSource(LaminateSpecification.DensityStatus.class)
    void carriesDensityStatusThroughToTheEstimate(LaminateSpecification.DensityStatus status) {
        var result = calculate(PRODUCT, 60, "300", roll("35.5", status));
        assertAvailable("19.17", status, result.laminate());
        assertAvailable("100.17", status, result.total());
    }

    @Test
    void computesTheKnownTotalWithoutLamination() {
        var result = calculate(PRODUCT, 60, "300", new FinishedOrderMass.NoLamination());
        assertAvailable("81", CONFIRMED, result.paper());
        assertInstanceOf(FinishedOrderMass.NotApplicable.class, result.laminate());
        assertAvailable("81", CONFIRMED, result.total());
    }

    @Test
    void preservesPaperWhenRollSpecificationOrDensityIsMissing() {
        var missingSpec = calculate(PRODUCT, 60, "300", new FinishedOrderMass.RollLamination(Optional.empty()));
        assertUnavailable(missingSpec, FinishedOrderMass.UnavailableReason.MISSING_LAMINATE_SPECIFICATION);
        var specWithoutDensity = specification(new RollLaminationEngine.Roll("test-film", decimal("305"), 125),
                Optional.empty());
        var missingDensity = calculate(PRODUCT, 60, "300",
                new FinishedOrderMass.RollLamination(Optional.of(specWithoutDensity)));
        assertUnavailable(missingDensity, FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY);
    }

    @Test
    void pouchLaminationKeepsTheCombinedMassUnavailable() {
        var result = calculate(PRODUCT, 60, "300", new FinishedOrderMass.PouchLamination());
        assertUnavailable(result, FinishedOrderMass.UnavailableReason.POUCH_MASS_UNSUPPORTED);
    }

    @Test
    void usesDecimalDimensionsWithoutRoundingAndIsInvariantUnderRotation() {
        var rotated = new LayoutInput.ProductSize(decimal("90.25"), decimal("50.5"));
        var original = new LayoutInput.ProductSize(decimal("50.5"), decimal("90.25"));
        var result = calculate(original, 3, "300", roll("35.5", CONFIRMED));
        assertAvailable("4.1018625", CONFIRMED, result.paper());
        assertAvailable("0.970774125", CONFIRMED, result.laminate());
        assertAvailable("5.072636625", CONFIRMED, result.total());
        assertEquals(result, calculate(rotated, 3, "300", roll("35.5", CONFIRMED)));
    }

    @Test
    void finishedMassIsIndependentOfRollOverhangAndPrintingSheetCount() {
        var wholeSheet = new LayoutInput.SheetSize(decimal("324"), decimal("487"));
        var narrowRoll = coveredPlan(wholeSheet, "305", Optional.of(ROTATED_90));
        var wideRoll = coveredPlan(wholeSheet, "330", Optional.empty());
        assertEquals(27L, narrowRoll.layout().capacity());
        assertEquals(30L, wideRoll.layout().capacity());
        assertEquals(3, narrowRoll.plan().sheetCount());
        assertEquals(2, wideRoll.plan().sheetCount());
        assertDecimal("891210", narrowRoll.plan().filmConsumedBothSidesMm2());
        assertDecimal("642840", wideRoll.plan().filmConsumedBothSidesMm2());
        assertDecimal("631152", wideRoll.plan().paperCoveredBothSidesMm2());
        assertNotEquals(narrowRoll.plan().roll().widthMm(), wideRoll.plan().roll().widthMm());

        for (var variant : Set.of(narrowRoll, wideRoll)) {
            var specification = specification(variant.plan().roll(), Optional.of(density("35.5", CONFIRMED)));
            var mass = calculate(variant.layout().product(), variant.plan().finishedQuantity().orElseThrow(), "300",
                    new FinishedOrderMass.RollLamination(Optional.of(specification)));
            assertAvailable("81", CONFIRMED, mass.paper());
            assertAvailable("19.17", CONFIRMED, mass.laminate());
            assertAvailable("100.17", CONFIRMED, mass.total());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "0,90,60,300,widthMm", "-1,90,60,300,widthMm", "50,0,60,300,heightMm",
            "50,-1,60,300,heightMm", "50,90,0,300,quantity", "50,90,-1,300,quantity",
            "50,90,60,0,paperGramsPerSquareMetre", "50,90,60,-1,paperGramsPerSquareMetre"
    })
    void rejectsNonPositivePaperInputs(String width, String height, int quantity, String density, String field) {
        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class,
                ENGINE.calculate(new FinishedOrderMass.Request(decimal(width), decimal(height), quantity,
                        decimal(density), new FinishedOrderMass.NoLamination())));
        assertEquals(CalculationIssue.Code.INVALID_VALUE, invalid.issues().get(0).code());
        assertEquals(Optional.of(field), invalid.issues().get(0).field());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void rejectsAProvidedNonPositiveFilmDensity(String density) {
        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class,
                ENGINE.calculate(new FinishedOrderMass.Request(PRODUCT, 60, decimal("300"), roll(density, ESTIMATED))));
        assertEquals(CalculationIssue.Code.INVALID_VALUE, invalid.issues().get(0).code());
        assertEquals(Optional.of("laminateDensity"), invalid.issues().get(0).field());
        assertAvailable("81", CONFIRMED, invalid.paper().orElseThrow());
    }

    @Test
    void preservesBothInvalidDensityDiagnosticsWithoutInventingPaperMass() {
        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class,
                ENGINE.calculate(new FinishedOrderMass.Request(PRODUCT, 60, decimal("0"), roll("-1", ESTIMATED))));

        assertEquals(List.of("paperGramsPerSquareMetre", "laminateDensity"),
                invalid.issues().stream().map(issue -> issue.field().orElseThrow()).toList());
        assertTrue(invalid.paper().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new FinishedOrderMass.InvalidInput(invalid.issues(),
                Optional.of(new FinishedOrderMass.Available(decimal("81"), CONFIRMED))));
    }

    @Test
    void invalidRollDensityKeepsAnEstimatedPaperMassWithItsOwnStatus() {
        var paperDensity = new FinishedOrderMass.PaperDensity(decimal("300"), ESTIMATED);
        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class, ENGINE.calculate(
                new FinishedOrderMass.Request(PRODUCT.widthMm(), PRODUCT.heightMm(), 60, Optional.of(paperDensity),
                        roll("0", CONFIRMED))));

        assertAvailable("81", ESTIMATED, invalid.paper().orElseThrow());
    }

    @Test
    void handlesUnrepresentableDecimalArithmeticWithATypedError() {
        var tiny = new BigDecimal(BigInteger.ONE, Integer.MAX_VALUE);
        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class,
                ENGINE.calculate(new FinishedOrderMass.Request(tiny, decimal("1.1"), 60,
                        decimal("300"), new FinishedOrderMass.NoLamination())));
        assertEquals(CalculationIssue.Code.MASS_LIMIT_EXCEEDED, invalid.issues().get(0).code());
    }

    @ParameterizedTest
    @CsvSource({"Thermal MATT,MATTE", "Roll matt 75,MATTE", "Thermal 125,GLOSSY", "GLOSS,GLOSSY"})
    void mapsTheBoxMarkingToTheFilmSurface(String label, LaminateSpecification.Surface surface) {
        assertEquals(surface, LaminateSpecification.Surface.fromBoxLabel(label));
    }

    private static FinishedOrderMass.Calculated calculate(LayoutInput.ProductSize product, int quantity,
                                                          String paperDensity, FinishedOrderMass.Lamination lamination) {
        return assertInstanceOf(FinishedOrderMass.Calculated.class,
                ENGINE.calculate(new FinishedOrderMass.Request(product, quantity, decimal(paperDensity), lamination)));
    }

    private static FinishedOrderMass.RollLamination roll(String gramsPerSquareMetre, LaminateSpecification.DensityStatus status) {
        var specification = specification(new RollLaminationEngine.Roll("test-film", decimal("305"), 125),
                Optional.of(density(gramsPerSquareMetre, status)));
        return new FinishedOrderMass.RollLamination(Optional.of(specification));
    }

    private static LaminateSpecification specification(RollLaminationEngine.Roll roll,
                                                        Optional<LaminateSpecification.ArealDensity> density) {
        var surface = roll.widthMm().compareTo(decimal("330")) == 0
                ? LaminateSpecification.Surface.MATTE : LaminateSpecification.Surface.GLOSSY;
        return new LaminateSpecification(roll, Optional.of("Test maker"), Optional.of("Test supplier"),
                "Synthetic roll", decimal("100"), surface, density);
    }

    private static LaminateSpecification.ArealDensity density(String gramsPerSquareMetre, LaminateSpecification.DensityStatus status) {
        return new LaminateSpecification.ArealDensity(decimal(gramsPerSquareMetre), "synthetic test fixture", status);
    }

    private static Variant coveredPlan(LayoutInput.SheetSize sheet, String width,
                                       Optional<LayoutInput.Orientation> productOrientation) {
        var zeroEdges = new LayoutInput.EdgesMm(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        var settings = new LayoutInput.Settings(zeroEdges, zeroEdges, zeroEdges, decimal("2.5"),
                Set.of(AS_GIVEN), Set.of(AS_GIVEN, ROTATED_90));
        var cut = assertInstanceOf(Cutting.Success.class, new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0)
                .calculate(new Cutting.Request(new LayoutInput(sheet, PRODUCT, settings), OptionalInt.of(60),
                        productOrientation)));
        var roll = new RollLaminationEngine.Roll("test-film-" + width, decimal(width), 75);
        var laminated = assertInstanceOf(RollLaminationEngine.Success.class, new RollLaminationEngine().calculate(
                new RollLaminationEngine.Request(sheet, AS_GIVEN, roll, cut.requiredSheets().orElseThrow(),
                        OptionalInt.of(60), Optional.of(cut.layout()))));
        return new Variant(cut.layout(), laminated.plan());
    }

    private record Variant(Layout layout, RollLaminationEngine.Plan plan) {}

    private static void assertUnavailable(FinishedOrderMass.Calculated result, FinishedOrderMass.UnavailableReason reason) {
        assertAvailable("81", CONFIRMED, result.paper());
        assertEquals(new FinishedOrderMass.DataUnavailable(reason), result.laminate());
        assertEquals(new FinishedOrderMass.DataUnavailable(reason), result.total());
    }

    private static void assertAvailable(String expectedGrams, LaminateSpecification.DensityStatus status,
                                        FinishedOrderMass.Measurement measurement) {
        var available = assertInstanceOf(FinishedOrderMass.Available.class, measurement);
        assertDecimal(expectedGrams, available.grams());
        assertEquals(status, available.densityStatus());
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, decimal(expected).compareTo(actual), actual::toPlainString);
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }
}
