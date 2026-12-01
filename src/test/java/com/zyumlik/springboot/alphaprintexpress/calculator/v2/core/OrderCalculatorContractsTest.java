package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.ESTIMATED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.GLOSSY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.COMMERCIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.PRODUCTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderCalculatorContractsTest {
    private static final int QUANTITY = 60;
    private static final LayoutInput GEOMETRY = geometry("324", "487", "50", "90");
    private static final Layout WIDE_GRID = grid();
    private static final Layout NARROW_GRID = grid(ROTATED_90);
    private static final Optional<FinishedOrderMass.PaperDensity> PAPER_DENSITY =
            Optional.of(new FinishedOrderMass.PaperDensity(decimal("300"), CONFIRMED));
    private static final Pricing.PriceTotals PRODUCTION_TOTALS = totals("95", "1.6", "96.0");
    private static final Pricing.PriceTotals COMMERCIAL_TOTALS = totals("81", "1.4", "84.0");
    private static final List<CalculationIssue> NO_RATE = List.of(new CalculationIssue(CalculationIssue.Code.MISSING_RATE,
            Optional.of("lamination"), Map.of()));

    @ParameterizedTest
    @CsvSource({"32,GLOSSY,12", "32,MATTE,17", "75,GLOSSY,12", "75,MATTE,17"})
    void standardUsesOneWideProductionVariantAndKeepsTheSurfaceTariff(int thickness,
            LaminateSpecification.Surface surface, String expectedRate) {
        var film = new OrderCalculator.Film(surface, thickness);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
        var snapshot = tariffs(film);
        var request = request(selection, snapshot, PRODUCTION, PAPER_DENSITY);
        var productionPlan = plan(film, "330", WIDE_GRID, 2);
        var result = new OrderCalculator.Result(request, priced(request, productionPlan, PRODUCTION_TOTALS), Optional.empty());

        assertEquals(30L, productionPlan.layout().capacity());
        assertEquals(2, productionPlan.requiredSheets());
        assertEquals(decimal("330"), selection.film().productionRollWidthMm());
        assertEquals(decimal("330"), productionPlan.lamination().orElseThrow().roll().widthMm());
        assertTrue(result.commercial().isEmpty());
        assertTrue(result.rollWidthWarning().isEmpty());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
        assertSame(snapshot, result.request().tariffs());
        assertEquals(Optional.of(film), snapshot.film());
        assertEquals(decimal(expectedRate), snapshot.rates().lamination().get(0).perSheet().rubles());
    }

    @ParameterizedTest
    @CsvSource({"125,GLOSSY", "125,MATTE", "250,GLOSSY", "250,MATTE"})
    void standardKeepsTwoThickFilmVariantsWithOneSnapshotAndOneSurface(int thickness,
            LaminateSpecification.Surface surface) {
        var film = new OrderCalculator.Film(surface, thickness);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.of(spec(film, ESTIMATED)));
        var snapshot = tariffs(film);
        var request = request(selection, snapshot, COMMERCIAL, PAPER_DENSITY);
        var productionPlan = plan(film, "305", NARROW_GRID, 3);
        var production = priced(request, productionPlan, PRODUCTION_TOTALS);
        var commercialPlan = plan(film, "330", WIDE_GRID, 2);
        var commercial = priced(request, commercialPlan, COMMERCIAL_TOTALS);
        var result = new OrderCalculator.Result(request, production, Optional.of(commercial));

        assertSame(snapshot, result.request().tariffs());
        assertSame(snapshot, assertInstanceOf(OrderCalculator.Priced.class, production.price()).tariffs());
        assertSame(snapshot, assertInstanceOf(OrderCalculator.Priced.class, commercial.price()).tariffs());
        assertEquals(List.of(1, 10, 25, 50, 100, 250, 500), snapshot.rates().lamination().stream()
                .map(TariffContext.Tier::minimumSheets).toList());
        assertHistoricalPrice(result, result.commercial().orElseThrow(), COMMERCIAL_TOTALS);
        assertSame(production, result.production());
        assertSame(commercial, result.commercial().orElseThrow());
        assertEquals(27L, productionPlan.layout().capacity());
        assertEquals(30L, commercialPlan.layout().capacity());
        assertEquals(3, productionPlan.requiredSheets());
        assertEquals(2, commercialPlan.requiredSheets());
        assertEquals(Map.of("assumedWidthMm", "330", "actualWidthMm", "305"),
                result.rollWidthWarning().orElseThrow().parameters());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
        assertEquals(ESTIMATED, assertInstanceOf(FinishedOrderMass.Available.class, mass.total()).densityStatus());
        assertEquals(0, decimal("100.17").compareTo(assertInstanceOf(FinishedOrderMass.Available.class, mass.total()).grams()));
    }

    @ParameterizedTest
    @CsvSource({"125,305,false", "125,330,true", "250,305,false", "250,330,true"})
    void explicitProWidthControlsCommercialVariantButNeverTheActualWidth(int thickness, String chosen, boolean dual) {
        var film = new OrderCalculator.Film(MATTE, thickness);
        var selection = new OrderCalculator.RollLamination(film, Optional.of(decimal(chosen)), Optional.empty());
        var request = request(selection, tariffs(film), PRODUCTION, PAPER_DENSITY);
        var production = priced(request, plan(film, "305", NARROW_GRID, 3), PRODUCTION_TOTALS);
        Optional<OrderCalculator.Variant> commercial = dual
                ? Optional.of(priced(request, plan(film, "330", WIDE_GRID, 2), COMMERCIAL_TOTALS)) : Optional.empty();
        var result = new OrderCalculator.Result(request, production, commercial);

        assertEquals(decimal("305"), selection.film().productionRollWidthMm());
        assertEquals(dual, result.commercial().isPresent());
        assertEquals(dual, result.rollWidthWarning().isPresent());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
        var wrongShape = dual ? Optional.<OrderCalculator.Variant>empty() : Optional.<OrderCalculator.Variant>of(production);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request, production, wrongShape));
    }

    @ParameterizedTest
    @EnumSource(Pricing.PriceBasis.class)
    void aMissingChosenPriceDoesNotHideOrSubstituteTheOtherVariant(Pricing.PriceBasis missingBasis) {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
        var request = request(selection, tariffs(film), missingBasis, PAPER_DENSITY);
        var productionPlan = plan(film, "305", NARROW_GRID, 3);
        var commercialPlan = plan(film, "330", WIDE_GRID, 2);
        var production = missingBasis == PRODUCTION ? unpriced(productionPlan)
                : priced(request, productionPlan, PRODUCTION_TOTALS);
        var commercial = missingBasis == COMMERCIAL ? unpriced(commercialPlan)
                : priced(request, commercialPlan, COMMERCIAL_TOTALS);
        var result = new OrderCalculator.Result(request, production, Optional.of(commercial));

        assertTrue(result.selectedTotals().isEmpty());
        assertSame(productionPlan, assertInstanceOf(OrderCalculator.Planned.class, result.production()).plan());
        assertSame(commercialPlan, assertInstanceOf(OrderCalculator.Planned.class, result.commercial().orElseThrow()).plan());
        var missing = missingBasis == PRODUCTION ? production : commercial;
        var available = missingBasis == PRODUCTION ? commercial : production;
        assertEquals(NO_RATE, assertInstanceOf(OrderCalculator.Unpriced.class, missing.price()).issues());
        assertEquals(missingBasis == PRODUCTION ? COMMERCIAL_TOTALS : PRODUCTION_TOTALS,
                assertInstanceOf(OrderCalculator.Priced.class, available.price()).totals());
    }

    @Test
    void anUnavailableCommercialLayoutDoesNotEraseTheProductionPrice() {
        var film = new OrderCalculator.Film(GLOSSY, 250);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
        var request = request(selection, tariffs(film), PRODUCTION, PAPER_DENSITY);
        var production = priced(request, plan(film, "305", NARROW_GRID, 3), PRODUCTION_TOTALS);
        var issue = new CalculationIssue(CalculationIssue.Code.MISSING_SETTING, Optional.of("lamination"), Map.of());
        var commercial = new OrderCalculator.NoPlan(List.of(issue));
        var result = new OrderCalculator.Result(request, production, Optional.of(commercial));

        assertSame(commercial, result.commercial().orElseThrow());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
        assertTrue(result.rollWidthWarning().isPresent());
    }

    @Test
    void commercialPriceIsOnlyIndicativeWithoutProductionCoverageAndPaperMassSurvives() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var layout = geometry("324", "487", "311", "450");
        var commercialGrid = new Layout(layout.sheet(), layout.product(), AS_GIVEN, AS_GIVEN, decimal("6.5"),
                decimal("18.5"), BigDecimal.ZERO, BigDecimal.ZERO, 1, 1);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.of(spec(film, CONFIRMED)));
        var request = request(layout, selection, tariffs(film), COMMERCIAL, PAPER_DENSITY);
        var lackOfCoverage = new CalculationIssue(CalculationIssue.Code.INCOMPLETE_LAMINATION_COVERAGE,
                Optional.of("layout"), Map.of());
        var noProduction = new OrderCalculator.NoPlan(List.of(lackOfCoverage));
        var commercial = priced(request, plan(film, "330", commercialGrid, QUANTITY), COMMERCIAL_TOTALS);
        var result = new OrderCalculator.Result(request, noProduction, Optional.of(commercial));

        assertThrows(IllegalArgumentException.class, () -> plan(film, "305", commercialGrid, QUANTITY));
        assertSame(noProduction, result.production());
        assertSame(commercial, result.commercial().orElseThrow());
        assertTrue(result.selectedTotals().isEmpty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
        assertInstanceOf(FinishedOrderMass.Available.class, mass.paper());
        assertEquals(new FinishedOrderMass.DataUnavailable(FinishedOrderMass.UnavailableReason.ROLL_COVERAGE_UNCONFIRMED),
                mass.total());
    }

    @ParameterizedTest
    @CsvSource({"false,true,MISSING_PAPER_DENSITY", "true,false,MISSING_LAMINATE_SPECIFICATION",
            "false,false,MISSING_PAPER_DENSITY;MISSING_LAMINATE_SPECIFICATION"})
    void unknownDensitiesLeaveOnlyTheKnownComponents(boolean knownPaper, boolean knownFilm, String reasonNames) {
        var film = new OrderCalculator.Film(MATTE, 32);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(),
                knownFilm ? Optional.of(spec(film, CONFIRMED)) : Optional.empty());
        var request = request(selection, tariffs(film), PRODUCTION, knownPaper ? PAPER_DENSITY : Optional.empty());
        var result = new OrderCalculator.Result(request,
                priced(request, plan(film, "330", WIDE_GRID, 2), PRODUCTION_TOTALS), Optional.empty());

        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
        assertEquals(knownPaper, mass.paper() instanceof FinishedOrderMass.Available);
        assertEquals(knownFilm, mass.laminate() instanceof FinishedOrderMass.Available);
        var reasons = assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass.total()).reasons();
        assertEquals(List.of(reasonNames.split(";")), reasons.stream().map(Enum::name).toList());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
    }

    @Test
    void missingPaperAndArealDensitiesAreBothRetainedWhenTheRollSpecExists() {
        var film = new OrderCalculator.Film(GLOSSY, 75);
        var nominalSpec = spec(film, CONFIRMED);
        var withoutDensity = new LaminateSpecification(nominalSpec.roll(), nominalSpec.manufacturer(), nominalSpec.supplier(),
                nominalSpec.nameOrArticle(), nominalSpec.lengthMetres(), nominalSpec.surface(), Optional.empty());
        var roll = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.of(withoutDensity));
        var request = request(roll, tariffs(film), PRODUCTION, Optional.empty());
        var result = new OrderCalculator.Result(request, unpriced(plan(film, "330", WIDE_GRID, 2)), Optional.empty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());

        assertEquals(new FinishedOrderMass.DataUnavailable(List.of(FinishedOrderMass.UnavailableReason.MISSING_PAPER_DENSITY,
                FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY)), mass.total());
    }

    @ParameterizedTest
    @CsvSource({"0,CONFIRMED", "-1,ESTIMATED"})
    void invalidRollDensityPreservesPricesAndPaperMassAcrossRollSelections(String gramsPerSquareMetre,
            LaminateSpecification.DensityStatus status) {
        var arealDensity = Optional.of(density(gramsPerSquareMetre, status));
        for (var requestedWidth : List.of(Optional.<BigDecimal>empty(), Optional.of(decimal("330")),
                Optional.of(decimal("305")))) {
            var production = thickFilmResult(requestedWidth, PRODUCTION, arealDensity, Optional.empty());
            var commercial = thickFilmResult(requestedWidth, COMMERCIAL, arealDensity, Optional.empty());
            assertHistoricalPrice(production, production.production(), PRODUCTION_TOTALS);
            if (commercial.commercial().isPresent()) {
                assertHistoricalPrice(commercial, commercial.commercial().orElseThrow(), COMMERCIAL_TOTALS);
            } else {
                assertTrue(commercial.selectedTotals().isEmpty());
            }
            assertTrue(production.request().invalidInput().isEmpty());
            var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class, production.mass());
            assertEquals(List.of(new CalculationIssue(CalculationIssue.Code.INVALID_VALUE,
                    Optional.of("laminateDensity"), Map.of())), invalid.issues());
            var paper = invalid.paper().orElseThrow();
            assertEquals(0, decimal("81").compareTo(paper.grams()));
            assertEquals(CONFIRMED, paper.densityStatus());
            assertEquals(invalid, commercial.mass());
        }
    }

    @Test
    void missingRollDensityLeavesPricesAvailableAndReturnsUnavailableRollAndTotalMass() {
        var result = thickFilmResult(Optional.empty(), COMMERCIAL, Optional.empty(), Optional.empty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
        var missing = new FinishedOrderMass.DataUnavailable(FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY);

        assertHistoricalPrice(result, result.commercial().orElseThrow(), COMMERCIAL_TOTALS);
        assertEquals(PRODUCTION_TOTALS, priceOf(result.production()).totals());
        assertEquals(0, decimal("81").compareTo(assertInstanceOf(FinishedOrderMass.Available.class, mass.paper()).grams()));
        assertEquals(missing, mass.laminate());
        assertEquals(missing, mass.total());
    }

    @ParameterizedTest
    @EnumSource(LaminateSpecification.DensityStatus.class)
    void positiveRollDensityDeterminesMassStatusWithoutChangingPrices(LaminateSpecification.DensityStatus status) {
        var result = thickFilmResult(Optional.of(decimal("330")), COMMERCIAL, Optional.of(density("35.5", status)),
                Optional.empty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
        var film = assertInstanceOf(FinishedOrderMass.Available.class, mass.laminate());
        var total = assertInstanceOf(FinishedOrderMass.Available.class, mass.total());

        assertHistoricalPrice(result, result.commercial().orElseThrow(), COMMERCIAL_TOTALS);
        assertEquals(PRODUCTION_TOTALS, priceOf(result.production()).totals());
        assertEquals(status, film.densityStatus());
        assertEquals(status, total.densityStatus());
        assertEquals(0, decimal("19.17").compareTo(film.grams()));
        assertEquals(0, decimal("100.17").compareTo(total.grams()));
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,PRODUCTION", "STANDARD,COMMERCIAL", "PRO,PRODUCTION", "PRO,COMMERCIAL"})
    void unavailableVariantIsNeverSubstitutedWhenRollDensityIsInvalid(String mode, Pricing.PriceBasis unavailable) {
        var requestedWidth = mode.equals("PRO") ? Optional.of(decimal("330")) : Optional.<BigDecimal>empty();
        var arealDensity = Optional.of(density("-1", CONFIRMED));
        var result = thickFilmResult(requestedWidth, unavailable, arealDensity, Optional.of(unavailable));
        var available = unavailable == PRODUCTION ? COMMERCIAL : PRODUCTION;
        var reselected = thickFilmResult(requestedWidth, available, arealDensity, Optional.of(unavailable));

        assertTrue(result.selectedTotals().isEmpty());
        assertHistoricalPrice(reselected, available == PRODUCTION ? reselected.production()
                : reselected.commercial().orElseThrow(), available == PRODUCTION ? PRODUCTION_TOTALS : COMMERCIAL_TOTALS);
        var variant = unavailable == PRODUCTION ? result.production() : result.commercial().orElseThrow();
        var planned = assertInstanceOf(OrderCalculator.Planned.class, variant);
        assertEquals(NO_RATE, assertInstanceOf(OrderCalculator.Unpriced.class, planned.price()).issues());
        assertInstanceOf(FinishedOrderMass.InvalidInput.class, result.mass());
    }

    @Test
    void noLaminationPlanRetainsPaperMassWithoutAnyRoll() {
        var request = request(new OrderCalculator.NoLamination(), tariffs(null), PRODUCTION, PAPER_DENSITY);
        var plan = new OrderCalculator.Plan(WIDE_GRID, QUANTITY, 2, Optional.empty());
        var result = new OrderCalculator.Result(request, priced(request, plan, PRODUCTION_TOTALS), Optional.empty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());

        assertInstanceOf(FinishedOrderMass.NotApplicable.class, mass.laminate());
        assertSame(mass.paper(), mass.total());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
        assertThrows(IllegalArgumentException.class,
                () -> new OrderCalculator.Result(request, priced(request, plan(new OrderCalculator.Film(MATTE, 32), "330",
                        WIDE_GRID, 2), PRODUCTION_TOTALS), Optional.empty()));
    }

    @Test
    void resolvedSnapshotRejectsSurfaceMismatchAndUnavailableSnapshotCannotYieldAPrice() {
        var gloss = new OrderCalculator.Film(GLOSSY, 125);
        var matte = new OrderCalculator.Film(MATTE, 125);
        var selection = new OrderCalculator.RollLamination(matte, Optional.empty(), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> request(selection, tariffs(gloss), PRODUCTION, PAPER_DENSITY));
        var sourceIssues = new ArrayList<>(NO_RATE);
        var unavailable = new OrderCalculator.UnavailableTariffs(sourceIssues);
        sourceIssues.clear();
        var request = request(selection, unavailable, PRODUCTION, PAPER_DENSITY);
        var productionPlan = plan(matte, "305", NARROW_GRID, 3);
        var commercialPlan = plan(matte, "330", WIDE_GRID, 2);

        var otherSnapshot = tariffs(matte);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                priced(otherSnapshot, productionPlan, PRODUCTION_TOTALS), Optional.of(unpriced(commercialPlan))));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                unpriced(productionPlan), Optional.of(priced(otherSnapshot, commercialPlan, COMMERCIAL_TOTALS))));
        assertEquals(NO_RATE, unavailable.issues());
        var result = new OrderCalculator.Result(request, unpriced(productionPlan), Optional.of(unpriced(commercialPlan)));
        assertSame(unavailable, result.request().tariffs());
        assertTrue(result.selectedTotals().isEmpty());
        assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
    }

    @Test
    void publicResultRejectsAPriceFromASeparateSnapshotEvenWithIdenticalRates() {
        var film = new OrderCalculator.Film(MATTE, 250);
        var snapshot = tariffs(film);
        var otherSnapshot = tariffs(film);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
        var request = request(selection, snapshot, PRODUCTION, PAPER_DENSITY);
        var productionPlan = plan(film, "305", NARROW_GRID, 3);
        var commercialPlan = plan(film, "330", WIDE_GRID, 2);

        assertEquals(snapshot, otherSnapshot);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                priced(request, productionPlan, PRODUCTION_TOTALS),
                Optional.of(priced(otherSnapshot, commercialPlan, COMMERCIAL_TOTALS))));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                priced(otherSnapshot, productionPlan, PRODUCTION_TOTALS),
                Optional.of(priced(request, commercialPlan, COMMERCIAL_TOTALS))));
    }

    @ParameterizedTest
    @ValueSource(ints = {32, 75})
    void rejectsProWidth305ForThinFilm(int thickness) {
        var film = new OrderCalculator.Film(GLOSSY, thickness);
        assertThrows(IllegalArgumentException.class,
                () -> new OrderCalculator.RollLamination(film, Optional.of(decimal("305")), Optional.empty()));
    }

    @Test
    void publicVariantsRejectWrongRollWidthThicknessSurfaceAndMaterial() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.of(spec(film, CONFIRMED)));
        var request = request(selection, tariffs(film), PRODUCTION, PAPER_DENSITY);
        var correct = priced(request, plan(film, "305", NARROW_GRID, 3), PRODUCTION_TOTALS);
        var commercial = Optional.<OrderCalculator.Variant>of(
                priced(request, plan(film, "330", WIDE_GRID, 2), COMMERCIAL_TOTALS));
        var incorrectMaterial = new OrderCalculator.RollPass(new RollLaminationEngine.Roll("different-stock",
                decimal("305"), 125), MATTE, AS_GIVEN);
        var problems = List.of(plan(film, "330", NARROW_GRID, 3),
                plan(new OrderCalculator.Film(MATTE, 250), "305", NARROW_GRID, 3),
                plan(new OrderCalculator.Film(GLOSSY, 125), "305", NARROW_GRID, 3),
                new OrderCalculator.Plan(NARROW_GRID, QUANTITY, 3, Optional.of(incorrectMaterial)),
                new OrderCalculator.Plan(NARROW_GRID, QUANTITY, 3, Optional.empty()));
        for (var wrongPlan : problems) {
            assertThrows(IllegalArgumentException.class,
                    () -> new OrderCalculator.Result(request, priced(request, wrongPlan, PRODUCTION_TOTALS), commercial));
        }
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request, correct,
                Optional.of(priced(request, plan(film, "305", NARROW_GRID, 3), COMMERCIAL_TOTALS))));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.RollLamination(film, Optional.empty(),
                Optional.of(spec(new OrderCalculator.Film(GLOSSY, 125), CONFIRMED))));
    }

    @Test
    void publicPlansRejectPartialCoverageAndSheetCountOrOrderMismatch() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        assertThrows(IllegalArgumentException.class, () -> plan(film, "305", WIDE_GRID, 2));
        assertThrows(IllegalArgumentException.class, () -> plan(film, "305", NARROW_GRID, 2));
        var clipped = new Layout(GEOMETRY.sheet(), GEOMETRY.product(), AS_GIVEN, AS_GIVEN, decimal("300"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 1, 1);
        assertThrows(IllegalArgumentException.class,
                () -> new OrderCalculator.Plan(clipped, QUANTITY, QUANTITY, Optional.empty()));
        var request = request(new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty()), tariffs(film),
                PRODUCTION, PAPER_DENSITY);
        var wrongQuantity = new OrderCalculator.Plan(NARROW_GRID, 26, 1, Optional.of(pass(film, "305")));
        var commercial = priced(request, plan(film, "330", WIDE_GRID, 2), COMMERCIAL_TOTALS);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                priced(request, wrongQuantity, PRODUCTION_TOTALS), Optional.of(commercial)));
    }

    @Test
    void fullyCoveredSixByFiveGridCannotBypassTheRequestedInterval() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var request = request(new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty()), tariffs(film),
                PRODUCTION, PAPER_DENSITY);
        var tightGrid = new Layout(GEOMETRY.sheet(), GEOMETRY.product(), AS_GIVEN, AS_GIVEN, decimal("12"),
                decimal("13.5"), decimal("50"), decimal("92.5"), 6, 5);
        var tightPlan = plan(film, "305", tightGrid, 2);
        var commercial = priced(request, plan(film, "330", WIDE_GRID, 2), COMMERCIAL_TOTALS);

        assertEquals(30, tightPlan.lamination().orElseThrow().products().orElseThrow().fullyCoveredPositionsPerSheet());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                priced(request, tightPlan, PRODUCTION_TOTALS), Optional.of(commercial)));

        var production = priced(request, plan(film, "305", NARROW_GRID, 3), PRODUCTION_TOTALS);
        var result = new OrderCalculator.Result(request, production, Optional.of(commercial));
        assertEquals(27, production.plan().lamination().orElseThrow().products().orElseThrow().fullyCoveredPositionsPerSheet());
        assertEquals(3, production.plan().requiredSheets());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
    }

    @ParameterizedTest
    @CsvSource({"90,52.5", "92.5,50", "92.5,53.5"})
    void rotatedGridWithWrongSpacingIsRejectedOnEitherAxis(String columnStepMm, String rowStepMm) {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var request = request(new OrderCalculator.RollLamination(film, Optional.of(decimal("305")), Optional.empty()),
                tariffs(film), PRODUCTION, PAPER_DENSITY);
        var wrongGrid = new Layout(GEOMETRY.sheet(), GEOMETRY.product(), AS_GIVEN, ROTATED_90,
                NARROW_GRID.firstProductXMm(), NARROW_GRID.firstProductYMm(), decimal(columnStepMm), decimal(rowStepMm),
                NARROW_GRID.columns(), NARROW_GRID.rows());
        var production = plan(film, "305", wrongGrid, 3);

        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(request,
                priced(request, production, PRODUCTION_TOTALS), Optional.empty()));
    }

    @ParameterizedTest
    @CsvSource({"0,PRODUCTION", "-1,PRODUCTION", "0,COMMERCIAL", "-1,COMMERCIAL"})
    void nonPositivePaperDensityInvalidatesBothPrices(String density, Pricing.PriceBasis selected) {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var request = request(new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty()), tariffs(film),
                selected, Optional.of(new FinishedOrderMass.PaperDensity(decimal(density), CONFIRMED)));
        var production = priced(request, plan(film, "305", NARROW_GRID, 3), PRODUCTION_TOTALS);
        var commercial = priced(request, plan(film, "330", WIDE_GRID, 2), COMMERCIAL_TOTALS);
        var result = new OrderCalculator.Result(request, production, Optional.of(commercial));

        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class, result.mass());
        assertEquals(Optional.of(invalid), request.invalidInput());
        assertEquals(CalculationIssue.Code.INVALID_VALUE, invalid.issues().get(0).code());
        assertEquals(Optional.of("paperGramsPerSquareMetre"), invalid.issues().get(0).field());
        assertTrue(result.selectedTotals().isEmpty());
        for (var variant : List.of(result.production(), result.commercial().orElseThrow())) {
            var planned = assertInstanceOf(OrderCalculator.Planned.class, variant);
            assertEquals(invalid.issues(), assertInstanceOf(OrderCalculator.Unpriced.class, planned.price()).issues());
        }
    }

    @Test
    void absentPaperDensityDoesNotInvalidateTheOrderPrice() {
        var request = request(new OrderCalculator.NoLamination(), tariffs(null), PRODUCTION, Optional.empty());
        var plan = new OrderCalculator.Plan(WIDE_GRID, QUANTITY, 2, Optional.empty());
        var result = new OrderCalculator.Result(request, priced(request, plan, PRODUCTION_TOTALS), Optional.empty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());

        assertEquals(new FinishedOrderMass.DataUnavailable(FinishedOrderMass.UnavailableReason.MISSING_PAPER_DENSITY),
                mass.paper());
        assertTrue(request.invalidInput().isEmpty());
        assertHistoricalPrice(result, result.production(), PRODUCTION_TOTALS);
    }

    @Test
    void variantRejectsSwappingPricesBetweenTwoPlansFromTheSameSnapshot() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var snapshot = tariffs(film);
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
        var productionRequest = request(selection, snapshot, PRODUCTION, PAPER_DENSITY);
        var commercialRequest = request(selection, snapshot, COMMERCIAL, PAPER_DENSITY);
        var productionPlan = plan(film, "305", NARROW_GRID, 3);
        var commercialPlan = plan(film, "330", WIDE_GRID, 2);
        var production = priced(productionRequest, productionPlan, PRODUCTION_TOTALS);
        var commercial = priced(commercialRequest, commercialPlan, COMMERCIAL_TOTALS);

        assertEquals(3, productionPlan.requiredSheets());
        assertEquals(2, commercialPlan.requiredSheets());
        assertHistoricalPrice(new OrderCalculator.Result(productionRequest, production, Optional.of(commercial)),
                production, PRODUCTION_TOTALS);
        assertHistoricalPrice(new OrderCalculator.Result(commercialRequest, production, Optional.of(commercial)),
                commercial, COMMERCIAL_TOTALS);

        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Planned(productionPlan, commercial.price()));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Planned(commercialPlan, production.price()));
    }

    private static OrderCalculator.Request request(OrderCalculator.Lamination lamination,
            OrderCalculator.TariffSnapshot tariffs, Pricing.PriceBasis basis,
            Optional<FinishedOrderMass.PaperDensity> paperDensity) {
        return request(GEOMETRY, lamination, tariffs, basis, paperDensity);
    }

    private static OrderCalculator.Request request(LayoutInput layout, OrderCalculator.Lamination lamination,
            OrderCalculator.TariffSnapshot tariffs, Pricing.PriceBasis basis,
            Optional<FinishedOrderMass.PaperDensity> paperDensity) {
        return new OrderCalculator.Request(layout, QUANTITY, "test-paper", paperDensity, Pricing.Chroma.COLOR_ONE_SIDE,
                lamination, Map.of(), tariffs, Optional.empty(), basis);
    }

    private static OrderCalculator.AvailableTariffs tariffs(OrderCalculator.Film film) {
        List<TariffContext.Tier> tiers = film == null ? List.of() : List.of(1, 10, 25, 50, 100, 250, 500).stream()
                .map(minimum -> new TariffContext.Tier(minimum, new TariffContext.Rate(
                        "test:" + film.surface() + ":" + film.thicknessMicrons() + ":" + minimum,
                        decimal(film.surface() == GLOSSY ? "12" : "17"))))
                .toList();
        var context = new TariffContext(TariffContext.Type.STANDARD, new TariffContext.Rate("test:paper", decimal("10")),
                Map.of(TariffContext.PrintSide.COLOR, List.of(new TariffContext.Tier(1,
                        new TariffContext.Rate("test:print", decimal("20"))))), tiers, Map.of());
        return new OrderCalculator.AvailableTariffs(context, Optional.ofNullable(film));
    }

    private static LaminateSpecification spec(OrderCalculator.Film film, LaminateSpecification.DensityStatus status) {
        return spec(film, Optional.of(density("35.5", status)));
    }

    private static LaminateSpecification spec(OrderCalculator.Film film,
            Optional<LaminateSpecification.ArealDensity> arealDensity) {
        var roll = pass(film, film.productionRollWidthMm().toPlainString()).roll();
        return new LaminateSpecification(roll, Optional.empty(), Optional.empty(), "Synthetic stock", decimal("100"),
                film.surface(), arealDensity);
    }

    private static LaminateSpecification.ArealDensity density(String value, LaminateSpecification.DensityStatus status) {
        return new LaminateSpecification.ArealDensity(decimal(value), "Synthetic", status);
    }

    private static OrderCalculator.Result thickFilmResult(Optional<BigDecimal> requestedWidth, Pricing.PriceBasis basis,
            Optional<LaminateSpecification.ArealDensity> density, Optional<Pricing.PriceBasis> unavailable) {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var selection = new OrderCalculator.RollLamination(film, requestedWidth, Optional.of(spec(film, density)));
        var request = request(selection, tariffs(film), basis, PAPER_DENSITY);
        var productionPlan = plan(film, "305", NARROW_GRID, 3);
        var production = unavailable.equals(Optional.of(PRODUCTION)) ? unpriced(productionPlan)
                : priced(request, productionPlan, PRODUCTION_TOTALS);
        Optional<OrderCalculator.Variant> commercial = request.commercialRollWidthMm().map(width -> {
            var commercialPlan = plan(film, width.toPlainString(), WIDE_GRID, 2);
            return unavailable.equals(Optional.of(COMMERCIAL)) ? unpriced(commercialPlan)
                    : priced(request, commercialPlan, COMMERCIAL_TOTALS);
        });
        return new OrderCalculator.Result(request, production, commercial);
    }

    private static void assertHistoricalPrice(OrderCalculator.Result result, OrderCalculator.Variant variant,
                                              Pricing.PriceTotals totals) {
        assertEquals(totals, priceOf(variant).totals());
        assertTrue(result.selectedTotals().isEmpty());
    }

    private static OrderCalculator.Priced priceOf(OrderCalculator.Variant variant) {
        return assertInstanceOf(OrderCalculator.Priced.class, assertInstanceOf(OrderCalculator.Planned.class, variant).price());
    }

    private static LayoutInput geometry(String sheetWidth, String sheetHeight, String width, String height) {
        var edges = new LayoutInput.EdgesMm(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        return new LayoutInput(new LayoutInput.SheetSize(decimal(sheetWidth), decimal(sheetHeight)),
                new LayoutInput.ProductSize(decimal(width), decimal(height)), new LayoutInput.Settings(edges, edges, edges,
                        decimal("2.5"), Set.of(AS_GIVEN), Set.of(AS_GIVEN, ROTATED_90)));
    }

    private static Layout grid(LayoutInput.Orientation... orientations) {
        var orientation = orientations.length == 0 ? Optional.<LayoutInput.Orientation>empty() : Optional.of(orientations[0]);
        var result = new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0)
                .calculate(new Cutting.Request(GEOMETRY, OptionalInt.of(QUANTITY), orientation));
        return assertInstanceOf(Cutting.Success.class, result).layout();
    }

    private static OrderCalculator.Plan plan(OrderCalculator.Film film, String width, Layout grid, int sheets) {
        return new OrderCalculator.Plan(grid, QUANTITY, sheets, Optional.of(pass(film, width)));
    }

    private static OrderCalculator.RollPass pass(OrderCalculator.Film film, String width) {
        var roll = new RollLaminationEngine.Roll("test-stock-" + film.surface() + "-" + width,
                decimal(width), film.thicknessMicrons());
        return new OrderCalculator.RollPass(roll, film.surface(), AS_GIVEN);
    }

    private static OrderCalculator.Planned priced(OrderCalculator.Request request, OrderCalculator.Plan plan,
            Pricing.PriceTotals totals) {
        return priced(assertInstanceOf(OrderCalculator.AvailableTariffs.class, request.tariffs()), plan, totals);
    }

    private static OrderCalculator.Planned priced(OrderCalculator.AvailableTariffs tariffs, OrderCalculator.Plan plan,
            Pricing.PriceTotals totals) {
        return new OrderCalculator.Planned(plan, new OrderCalculator.Priced(plan, tariffs, totals));
    }

    private static OrderCalculator.Planned unpriced(OrderCalculator.Plan plan) {
        return new OrderCalculator.Planned(plan, new OrderCalculator.Unpriced(NO_RATE));
    }

    private static Pricing.PriceTotals totals(String raw, String unit, String order) {
        return new Pricing.PriceTotals(decimal(raw), decimal(unit), decimal(order));
    }

    private static BigDecimal decimal(String amount) {
        return new BigDecimal(amount);
    }
}
