package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_PAPER_DENSITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.POUCH_MASS_UNSUPPORTED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalculatorContractsTest {
    private static final LayoutInput GEOMETRY = layoutInput(Set.of(AS_GIVEN, ROTATED_90));
    private static final Layout PRODUCTION_LAYOUT = grid(5, 5);
    private static final Pricing.ProductionPlan PRODUCTION =
            new Pricing.ProductionPlan(PRODUCTION_LAYOUT, 3, Optional.of(decimal("305")));
    private static final FinishedOrderMass.Calculated MASS = assertInstanceOf(FinishedOrderMass.Calculated.class,
            new FinishedOrderMass().calculate(new FinishedOrderMass.Request(GEOMETRY.product(), 59, decimal("300"),
                    new FinishedOrderMass.RollLamination(Optional.empty()))));
    private static final Pricing.PriceTotals PRODUCTION_TOTALS =
            new Pricing.PriceTotals(decimal("100.93"), decimal("1.7"), decimal("100.3"));
    private static final Pricing.CommercialQuote COMMERCIAL = new Pricing.CommercialQuote(
            grid(6, 5), 2, decimal("330"),
            new Pricing.PriceTotals(decimal("81.00"), decimal("1.4"), decimal("82.6")));
    private static final List<CalculationIssue> MISSING_PRICE = List.of(new CalculationIssue(
            CalculationIssue.Code.MISSING_RATE, Optional.of("tariffs.printing"), Map.of("side", "COLOR")));

    @Test
    void cuttingAcceptsCapacityOnlyAndExplicitQuantityWithoutACommercialContext() {
        Cutting.Request capacityOnly = new Cutting.Request(GEOMETRY, OptionalInt.empty());
        Cutting.Request counted = new Cutting.Request(GEOMETRY, OptionalInt.of(59));
        Cutting cutting = request -> {
            assertSame(GEOMETRY, request.layout());
            return new Cutting.Success(PRODUCTION_LAYOUT,
                    request.quantity().isPresent() ? OptionalInt.of(3) : OptionalInt.empty(), List.of());
        };

        var capacity = assertInstanceOf(Cutting.Success.class, cutting.calculate(capacityOnly));
        assertEquals(25, capacity.layout().capacity());
        assertTrue(capacity.requiredSheets().isEmpty());
        assertEquals(OptionalInt.of(3),
                assertInstanceOf(Cutting.Success.class, cutting.calculate(counted)).requiredSheets());
        assertEquals(OptionalInt.of(0), new Cutting.Request(GEOMETRY, OptionalInt.of(0)).quantity());
    }

    @Test
    void pricingPassesTheSameGeometryAndAnIndependentTariffContext() {
        var tariffs = new TariffContext(TariffContext.Type.AGENCY, rate("paper", "0.00"),
                Map.of(TariffContext.PrintSide.COLOR, List.of(new TariffContext.Tier(1000, rate("color", "1.37")))),
                List.of(), Map.of(Pricing.Operation.CUTTING, rate("cutting", "0.13")));
        var film = new Pricing.WithLamination("film", 125, List.of(decimal("305")), Optional.of(decimal("330")));
        var request = new Pricing.Request(GEOMETRY, 59, new Pricing.Paper("paper", 300),
                Pricing.Chroma.COLOR_ONE_SIDE, film, Map.of(Pricing.Operation.CUTTING, 1), tariffs,
                Optional.of(new Pricing.LongSheetRule(decimal("487"), decimal("1.5"))), Optional.empty());

        Pricing pricing = input -> {
            assertSame(new Cutting.Request(GEOMETRY, OptionalInt.empty()).layout(), input.layout());
            assertEquals(59, input.quantity());
            assertEquals(300, input.paper().densityGramsPerSquareMetre());
            assertSame(tariffs, input.tariffs());
            assertSame(film, input.lamination());
            assertEquals(Pricing.Chroma.COLOR_ONE_SIDE, input.chroma());
            assertEquals(Map.of(Pricing.Operation.CUTTING, 1), input.operationsPerProduct());
            assertEquals(decimal("1.5"), input.longSheetRule().orElseThrow().multiplier());
            assertTrue(input.requestedPriceBasis().isEmpty());
            return quoted(Pricing.PriceBasis.PRODUCTION, List.of());
        };

        var result = assertInstanceOf(Pricing.Quoted.class, pricing.calculate(request));
        assertEquals(PRODUCTION_TOTALS, result.selectedTotals());
        assertTrue(result.warnings().isEmpty());
        assertEquals(decimal("0.00"), tariffs.paperPerSheet().rubles());
    }

    @Test
    void inputCollectionsAreSnapshotsIncludingNestedRateTiers() {
        var orientations = EnumSet.of(AS_GIVEN);
        var geometry = layoutInput(orientations);
        var tiers = new ArrayList<>(List.of(new TariffContext.Tier(1, rate("color", "1.37"))));
        var tariffs = new TariffContext(TariffContext.Type.STANDARD, rate("paper", "0.22"),
                Map.of(TariffContext.PrintSide.COLOR, tiers), List.of(), Map.of());
        var rolls = new ArrayList<>(List.of(decimal("305")));
        var film = new Pricing.WithLamination("film", 125, rolls, Optional.empty());
        var operations = new HashMap<>(Map.of(Pricing.Operation.CREASING, 2));
        var request = new Pricing.Request(geometry, 59, new Pricing.Paper("paper", 300),
                Pricing.Chroma.COLOR_ONE_SIDE, film, operations, tariffs, Optional.empty(), Optional.empty());

        orientations.add(ROTATED_90);
        tiers.clear();
        rolls.clear();
        operations.clear();
        assertEquals(Set.of(AS_GIVEN), geometry.settings().allowedProductOrientations());
        assertEquals(1, tariffs.printing().get(TariffContext.PrintSide.COLOR).size());
        assertEquals(List.of(decimal("305")), film.availableRollWidthsMm());
        assertEquals(Map.of(Pricing.Operation.CREASING, 2), request.operationsPerProduct());
        assertThrows(UnsupportedOperationException.class, () -> request.operationsPerProduct().clear());
    }

    @Test
    void requestRepresentsAnOrderWithoutLaminationOrOptionalOverrides() {
        var tariffs = new TariffContext(TariffContext.Type.STANDARD, rate("paper", "0.22"),
                Map.of(), List.of(), Map.of());
        var request = new Pricing.Request(GEOMETRY, 59, new Pricing.Paper("paper", 300),
                Pricing.Chroma.MONO_ONE_SIDE, new Pricing.NoLamination(), Map.of(), tariffs,
                Optional.empty(), Optional.empty());

        assertInstanceOf(Pricing.NoLamination.class, request.lamination());
        assertTrue(request.longSheetRule().isEmpty());
        assertTrue(request.requestedPriceBasis().isEmpty());
    }

    @Test
    void commercialPriceLeavesPhysicalPlanAndMassSeparateAndCarriesStructuredWarnings() {
        var parameters = new HashMap<>(Map.of("assumedWidthMm", "330"));
        var warning = new CalculationIssue(CalculationIssue.Code.COMMERCIAL_ASSUMPTION,
                Optional.of("lamination"), parameters);
        var warnings = new ArrayList<>(List.of(warning));
        var quote = quoted(Pricing.PriceBasis.COMMERCIAL, warnings);
        parameters.clear();
        warnings.clear();

        assertEquals(COMMERCIAL.totals(), quote.selectedTotals());
        assertEquals(2, quote.commercial().orElseThrow().requiredSheets());
        assertEquals(3, quote.production().requiredSheets());
        assertEquals(PRODUCTION_LAYOUT, quote.production().layout());
        BigDecimal actualRollWidth = quote.production().rollWidthMm().orElseThrow();
        var commercial = quote.commercial().orElseThrow();
        assertEquals(decimal("260.0"), occupiedWidth(quote.production().layout()));
        assertTrue(occupiedWidth(quote.production().layout()).compareTo(actualRollWidth) <= 0);
        assertTrue(occupiedWidth(commercial.layout()).compareTo(actualRollWidth) > 0);
        assertTrue(occupiedWidth(commercial.layout()).compareTo(commercial.assumedRollWidthMm()) <= 0);
        assertEquals(MASS, quote.mass());
        assertEquals(List.of(warning), quote.warnings());
        assertEquals(Optional.of("lamination"), warning.field());
        assertEquals(Map.of("assumedWidthMm", "330"), warning.parameters());
        assertThrows(IllegalArgumentException.class, () -> new Pricing.Quoted(PRODUCTION, MASS,
                PRODUCTION_TOTALS, Optional.empty(), Pricing.PriceBasis.COMMERCIAL, List.of()));
    }

    @ParameterizedTest
    @ValueSource(classes = {Pricing.Quoted.class, Pricing.DataUnavailable.class})
    void pricingResultsWithMassHaveOnlyTheirPublicCanonicalConstructorAndNoPublicFactory(Class<?> type) {
        assertTrue(type.isRecord());
        assertEquals(1, type.getConstructors().length);
        assertFalse(Arrays.stream(type.getMethods()).anyMatch(method -> Modifier.isStatic(method.getModifiers())
                && method.getReturnType().isAssignableFrom(type)));
    }

    @ParameterizedTest
    @EnumSource(Pricing.PriceBasis.class)
    void aQuoteRejectsNonApplicableLaminateMassForTheActualRollOnEitherPriceBasis(Pricing.PriceBasis basis) {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var mass = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.NotApplicable());

        assertThrows(IllegalArgumentException.class, () -> new Pricing.Quoted(PRODUCTION, mass,
                PRODUCTION_TOTALS, Optional.of(COMMERCIAL), basis, List.of()));
    }

    @Test
    void aQuoteKeepsTheTotalMassUnavailableWhenTheFilmDensityIsMissing() {
        var paper = new FinishedOrderMass.Available(decimal("81"), LaminateSpecification.DensityStatus.CONFIRMED);
        var missingFilm = new FinishedOrderMass.DataUnavailable(FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY);
        var mass = new FinishedOrderMass.Calculated(paper, missingFilm);
        var quote = new Pricing.Quoted(PRODUCTION, mass, PRODUCTION_TOTALS, Optional.empty(),
                Pricing.PriceBasis.PRODUCTION, List.of());

        assertEquals(PRODUCTION_TOTALS, quote.selectedTotals());
        assertEquals(paper, quote.mass().paper());
        assertEquals(missingFilm, quote.mass().laminate());
        assertEquals(missingFilm, quote.mass().total());
    }

    @Test
    void aQuoteAcceptsCalculatedLaminateMassForTheActualRoll() {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var film = new FinishedOrderMass.Available(decimal("19.17"), CONFIRMED);
        var mass = new FinishedOrderMass.Calculated(paper, film);
        var quote = new Pricing.Quoted(PRODUCTION, mass, PRODUCTION_TOTALS, Optional.empty(),
                Pricing.PriceBasis.PRODUCTION, List.of());

        assertEquals(film, quote.mass().laminate());
        assertEquals(new FinishedOrderMass.Available(decimal("100.17"), CONFIRMED), quote.mass().total());
    }

    @Test
    void aQuoteAcceptsPaperOnlyMassForAnOrderWithoutLamination() {
        var plan = new Pricing.ProductionPlan(PRODUCTION_LAYOUT, 3, Optional.empty());
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var mass = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.NotApplicable());
        var quote = new Pricing.Quoted(plan, mass, PRODUCTION_TOTALS, Optional.empty(),
                Pricing.PriceBasis.PRODUCTION, List.of());

        assertInstanceOf(FinishedOrderMass.NotApplicable.class, quote.mass().laminate());
        assertSame(paper, quote.mass().total());
    }

    @Test
    void unavailablePriceRejectsNonApplicableLaminateMassForTheActualRoll() {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var mass = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.NotApplicable());

        assertThrows(IllegalArgumentException.class, () -> new Pricing.DataUnavailable(
                MISSING_PRICE, Optional.of(PRODUCTION), Optional.of(mass)));
    }

    @Test
    void unavailablePriceKeepsCalculatedMassForTheActualRoll() {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var film = new FinishedOrderMass.Available(decimal("19.17"), CONFIRMED);
        var mass = new FinishedOrderMass.Calculated(paper, film);
        var result = new Pricing.DataUnavailable(MISSING_PRICE, Optional.of(PRODUCTION), Optional.of(mass));

        assertSame(PRODUCTION, result.production().orElseThrow());
        assertSame(mass, result.mass().orElseThrow());
        assertEquals(new FinishedOrderMass.Available(decimal("100.17"), CONFIRMED),
                result.mass().orElseThrow().total());
    }

    @Test
    void unavailablePriceKeepsTheMissingRollDensityDiagnostic() {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var missingFilm = new FinishedOrderMass.DataUnavailable(MISSING_AREAL_DENSITY);
        var mass = new FinishedOrderMass.Calculated(paper, missingFilm);
        var result = new Pricing.DataUnavailable(MISSING_PRICE, Optional.of(PRODUCTION), Optional.of(mass));

        assertSame(missingFilm, result.mass().orElseThrow().laminate());
        assertSame(missingFilm, result.mass().orElseThrow().total());
    }

    @Test
    void unavailablePriceKeepsPaperOnlyMassWithoutLamination() {
        var plan = new Pricing.ProductionPlan(PRODUCTION_LAYOUT, 3, Optional.empty());
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        var mass = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.NotApplicable());
        var result = new Pricing.DataUnavailable(MISSING_PRICE, Optional.of(plan), Optional.of(mass));

        assertInstanceOf(FinishedOrderMass.NotApplicable.class, result.mass().orElseThrow().laminate());
        assertSame(paper, result.mass().orElseThrow().total());
    }

    @Test
    void unavailablePriceKeepsEitherComponentIndependently() {
        var planOnly = new Pricing.DataUnavailable(MISSING_PRICE, Optional.of(PRODUCTION), Optional.empty());
        assertSame(PRODUCTION, planOnly.production().orElseThrow());
        assertTrue(planOnly.mass().isEmpty());

        var massOnly = new Pricing.DataUnavailable(MISSING_PRICE, Optional.empty(), Optional.of(MASS));
        assertTrue(massOnly.production().isEmpty());
        assertSame(MASS, massOnly.mass().orElseThrow());
    }

    @ParameterizedTest
    @EnumSource(Pricing.PriceBasis.class)
    void pricingResultsRejectPouchDiagnosticsWhenTheProductionPlanUsesARoll(Pricing.PriceBasis basis) {
        var paper = new FinishedOrderMass.Available(decimal("81"), CONFIRMED);
        for (var reasons : List.of(List.of(POUCH_MASS_UNSUPPORTED), List.of(MISSING_AREAL_DENSITY,
                POUCH_MASS_UNSUPPORTED))) {
            var mass = new FinishedOrderMass.Calculated(paper, new FinishedOrderMass.DataUnavailable(reasons));

            assertThrows(IllegalArgumentException.class, () -> new Pricing.Quoted(PRODUCTION, mass, PRODUCTION_TOTALS,
                    Optional.of(COMMERCIAL), basis, List.of()));
            assertThrows(IllegalArgumentException.class, () -> new Pricing.DataUnavailable(
                    MISSING_PRICE, Optional.of(PRODUCTION), Optional.of(mass)));
        }
    }

    @Test
    void pricingResultsKeepPouchMassDiagnosticsWhenNoRollIsSpecified() {
        var plan = new Pricing.ProductionPlan(PRODUCTION_LAYOUT, 3, Optional.empty());
        var request = new FinishedOrderMass.Request(GEOMETRY.product(), 60, decimal("300"),
                new FinishedOrderMass.PouchLamination());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, new FinishedOrderMass().calculate(request));
        var expected = new FinishedOrderMass.DataUnavailable(POUCH_MASS_UNSUPPORTED);
        var quote = new Pricing.Quoted(plan, mass, PRODUCTION_TOTALS, Optional.empty(),
                Pricing.PriceBasis.PRODUCTION, List.of());
        var unavailable = new Pricing.DataUnavailable(MISSING_PRICE, Optional.of(plan), Optional.of(mass));

        assertEquals(expected, quote.mass().total());
        assertEquals(expected, unavailable.mass().orElseThrow().laminate());
        assertEquals(expected, unavailable.mass().orElseThrow().total());
    }

    @Test
    void pricingResultsKeepAllIndependentMassDiagnosticsForTheActualRoll() {
        var paper = new FinishedOrderMass.DataUnavailable(MISSING_PAPER_DENSITY);
        var film = new FinishedOrderMass.DataUnavailable(MISSING_AREAL_DENSITY);
        var mass = new FinishedOrderMass.Calculated(paper, film);
        var expected = new FinishedOrderMass.DataUnavailable(List.of(MISSING_PAPER_DENSITY, MISSING_AREAL_DENSITY));
        var quote = new Pricing.Quoted(PRODUCTION, mass, PRODUCTION_TOTALS, Optional.empty(),
                Pricing.PriceBasis.PRODUCTION, List.of());
        var unavailable = new Pricing.DataUnavailable(MISSING_PRICE, Optional.of(PRODUCTION), Optional.of(mass));

        assertEquals(expected, quote.mass().total());
        assertEquals(expected, unavailable.mass().orElseThrow().total());
        assertEquals(MISSING_PRICE, unavailable.issues());
    }

    @Test
    void successfulSheetCountsAndMassMeasurementsRejectNegativeValues() {
        assertThrows(IllegalArgumentException.class,
                () -> new Cutting.Success(PRODUCTION_LAYOUT, OptionalInt.of(-1), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new Pricing.ProductionPlan(PRODUCTION_LAYOUT, -1, Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> new Pricing.CommercialQuote(COMMERCIAL.layout(), -1, decimal("330"), COMMERCIAL.totals()));
        assertThrows(IllegalArgumentException.class,
                () -> new FinishedOrderMass.Available(decimal("-0.1"), LaminateSpecification.DensityStatus.CONFIRMED));
    }

    @Test
    void zeroSheetsRemainRepresentableInResultModels() {
        assertEquals(OptionalInt.of(0),
                new Cutting.Success(PRODUCTION_LAYOUT, OptionalInt.of(0), List.of()).requiredSheets());
        assertEquals(0, new Pricing.ProductionPlan(PRODUCTION_LAYOUT, 0, Optional.empty()).requiredSheets());
        assertEquals(0,
                new Pricing.CommercialQuote(COMMERCIAL.layout(), 0, decimal("330"), COMMERCIAL.totals()).requiredSheets());
    }

    @ParameterizedTest
    @CsvSource({"2, 1, 0, 0", "2, 1, -0.1, 0", "1, 2, 0, 0", "1, 2, 0, -0.1"})
    void aRepeatedAxisRequiresPositiveSpacing(int columns, int rows, String columnStepMm, String rowStepMm) {
        assertThrows(IllegalArgumentException.class, () -> grid(columns, rows, columnStepMm, rowStepMm));
    }

    @Test
    void aSingleRowAndColumnNeedNoSpacing() {
        assertEquals(1, grid(1, 1, "0", "0").capacity());
    }

    @Test
    void cuttingFailuresDescribeWhatStoppedTheCurrentCalculation() {
        var invalid = new CalculationIssue(CalculationIssue.Code.INVALID_VALUE,
                Optional.of("product.widthMm"), Map.of("value", "-1"));
        var missing = new CalculationIssue(CalculationIssue.Code.MISSING_SETTING,
                Optional.of("cutMarkIntervalMm"), Map.of());
        var impossible = new CalculationIssue(CalculationIssue.Code.DOES_NOT_FIT, Optional.empty(),
                Map.of("sheetWidthMm", "324"));
        var issues = new ArrayList<>(List.of(invalid));
        Cutting.Result result = new Cutting.InvalidInput(issues);
        issues.clear();

        assertEquals(List.of(invalid), assertInstanceOf(Cutting.InvalidInput.class, result).issues());
        assertEquals(List.of(missing), new Cutting.DataUnavailable(List.of(missing)).issues());
        assertEquals(List.of(impossible), new Cutting.Infeasible(List.of(impossible)).issues());
        assertThrows(IllegalArgumentException.class, () -> new Cutting.Infeasible(List.of()));
    }

    @Test
    void onlyTheCurrentSuccessfulPricingResultSuppliesASelectedPrice() {
        var invalid = new CalculationIssue(CalculationIssue.Code.INVALID_VALUE,
                Optional.of("quantity"), Map.of("value", "-1"));
        var missing = new CalculationIssue(CalculationIssue.Code.MISSING_RATE,
                Optional.of("tariffs.printing"), Map.of("side", "COLOR"));
        var impossible = new CalculationIssue(CalculationIssue.Code.NO_COMPATIBLE_ROLL,
                Optional.of("lamination"), Map.of("thicknessMicrons", "125"));
        var unavailable = new Pricing.DataUnavailable(List.of(missing), Optional.of(PRODUCTION), Optional.of(MASS));
        var infeasible = new Pricing.Infeasible(List.of(impossible), Optional.empty());
        var previous = quoted(Pricing.PriceBasis.PRODUCTION, List.of());
        assertEquals(Optional.of(PRODUCTION_TOTALS), selectedTotals(previous));

        for (Pricing.Result current : List.of(new Pricing.InvalidInput(List.of(invalid)), unavailable, infeasible)) {
            assertTrue(selectedTotals(current).isEmpty());
        }
        assertEquals(Optional.of(PRODUCTION), unavailable.production());
        assertEquals(Optional.of(MASS), unavailable.mass());
        var unavailableWithoutPlan = new Pricing.DataUnavailable(List.of(missing), Optional.empty(), Optional.of(MASS));
        assertTrue(unavailableWithoutPlan.production().isEmpty());
        assertEquals(Optional.of(MASS), unavailableWithoutPlan.mass());
    }

    @Test
    void aCommercialEstimateDoesNotTurnAnInfeasiblePlanIntoAQuote() {
        // Synthetic square: either orientation exceeds the confirmed roll width.
        var product = new LayoutInput.ProductSize(decimal("310"), decimal("310"));
        var layout = new Layout(GEOMETRY.sheet(), product, AS_GIVEN, AS_GIVEN,
                decimal("3"), decimal("4"), BigDecimal.ZERO, BigDecimal.ZERO, 1, 1);
        var totals = new Pricing.PriceTotals(decimal("0.75"), decimal("0.30"), decimal("0.90"));
        var estimate = new Pricing.CommercialQuote(layout, 3, decimal("330"), totals);
        var actualRollWidth = decimal("305");
        var issue = new CalculationIssue(CalculationIssue.Code.NO_COMPATIBLE_ROLL, Optional.of("lamination"),
                Map.of("availableWidthMm", actualRollWidth.toPlainString()));
        var result = new Pricing.Infeasible(List.of(issue), Optional.of(estimate));

        assertTrue(product.widthMm().compareTo(actualRollWidth) > 0);
        assertTrue(product.heightMm().compareTo(actualRollWidth) > 0);
        assertTrue(occupiedWidth(layout).compareTo(estimate.assumedRollWidthMm()) <= 0);
        assertEquals(Optional.of(estimate), result.indicativeEstimate());
        assertTrue(selectedTotals(result).isEmpty());
    }

    private static Optional<Pricing.PriceTotals> selectedTotals(Pricing.Result current) {
        return current instanceof Pricing.Quoted quote ? Optional.of(quote.selectedTotals()) : Optional.empty();
    }

    private static Pricing.Quoted quoted(Pricing.PriceBasis basis, List<CalculationIssue> warnings) {
        return new Pricing.Quoted(PRODUCTION, MASS, PRODUCTION_TOTALS, Optional.of(COMMERCIAL), basis, warnings);
    }

    private static LayoutInput layoutInput(Set<LayoutInput.Orientation> productOrientations) {
        var edges = new LayoutInput.EdgesMm(decimal("1"), decimal("2"), decimal("3"), decimal("4"));
        return new LayoutInput(new LayoutInput.SheetSize(decimal("324"), decimal("487")),
                new LayoutInput.ProductSize(decimal("50"), decimal("90")),
                new LayoutInput.Settings(edges, edges, edges, decimal("2.5"), Set.of(AS_GIVEN), productOrientations));
    }

    private static Layout grid(int columns, int rows) {
        return grid(columns, rows, "52.5", "92.5");
    }

    private static Layout grid(int columns, int rows, String columnStepMm, String rowStepMm) {
        return new Layout(GEOMETRY.sheet(), GEOMETRY.product(), AS_GIVEN, AS_GIVEN,
                decimal("3"), decimal("4"), decimal(columnStepMm), decimal(rowStepMm), columns, rows);
    }

    private static BigDecimal occupiedWidth(Layout layout) {
        return layout.product().widthMm()
                .add(layout.columnStepMm().multiply(BigDecimal.valueOf(layout.columns() - 1)));
    }

    private static TariffContext.Rate rate(String key, String rubles) {
        return new TariffContext.Rate(key, decimal(rubles));
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }
}
