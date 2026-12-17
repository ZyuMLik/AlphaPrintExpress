package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.COMMERCIAL_ASSUMPTION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.COMPATIBILITY_LAYOUT;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.CONFLICTING_ROLL_MATERIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.DOES_NOT_FIT;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.FEED_ORIENTATION_UNSUPPORTED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.INVALID_VALUE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_RATE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_SETTING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.NO_COMPATIBLE_ROLL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.RATE_READ_FAILED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.ROLL_CATALOG_UNAVAILABLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.MISSING_PAPER_DENSITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass.UnavailableReason.ROLL_COVERAGE_UNCONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.Operation.CUTTING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.COMMERCIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.PRODUCTION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.FailureKind.DATA_UNAVAILABLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.FailureKind.INFEASIBLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.FailureKind.INVALID_INPUT;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.COLOR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.STANDARD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultOrderCalculatorTest {
    private static final CompatibilityProfile GEOMETRY = CompatibilityProfile.CALCULATOR_1_0;
    private static final OrderCalculator.Film FILM = new OrderCalculator.Film(MATTE, 125);
    private static final OrderCalculator.RollLamination ROLL =
            new OrderCalculator.RollLamination(FILM, Optional.empty(), Optional.empty());
    private static final Optional<FinishedOrderMass.PaperDensity> PAPER_DENSITY = paperDensity("300");
    private static final LaminateSpecification ACTUAL_ROLL = material("actual", "35.5");
    private static final TariffContext.Selection SELECTION = new TariffContext.Selection(new Pricing.Paper("paper", 300),
            Optional.of(new TariffContext.FilmSelection("Матовая рулонная", 125)));
    private static final List<LayoutInput.Orientation> DIRECT = List.of(AS_GIVEN);
    private static final ProductionPlanner.Technology UNKNOWN = new ProductionPlanner.Technology(Optional.empty(),
            Optional.empty());
    private static final PricingEngine.Settings AUTO = new PricingEngine.Settings(PricingEngine.Mode.STANDARD,
            PricingEngine.LongSheetProfile.DEFAULT, Optional.empty());

    @Test
    void calculatesAndRoundsAnOrdinaryOrderWithoutLaminationSources() {
        var rates = new TariffContext(STANDARD, rate("paper", "0.5"), Map.of(COLOR, List.of(tier(1, "0.25"))),
                List.of(), Map.of(), Optional.of(new TariffContext.Selection(SELECTION.paper(), Optional.empty())));
        var snapshot = new OrderCalculator.AvailableTariffs(rates, Optional.empty());
        var order = request(layout("487", "50", "90"), 3, new OrderCalculator.NoLamination(), snapshot, PAPER_DENSITY,
                Pricing.Chroma.COLOR_ONE_SIDE, Map.of(), PRODUCTION);
        var result = calculator(UNKNOWN).calculate(order);

        assertTrue(result.commercial().isEmpty());
        assertTrue(result.rollWidthWarning().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order, result.production(),
                result.commercial(), Optional.of(forgedWidthWarning())));
        var production = planned(result.production());
        assertEquals(1, production.plan().requiredSheets());
        assertTrue(production.plan().lamination().isEmpty());
        assertEquals(List.of(COMPATIBILITY_LAYOUT), codes(production.warnings()));
        amounts(result.selectedTotals().orElseThrow(), "0.75", "0.30", "0.90");
        var mass = mass(result);
        availableMass(mass.paper(), "4.05");
        assertInstanceOf(FinishedOrderMass.NotApplicable.class, mass.laminate());
        assertSame(mass.paper(), mass.total());
    }

    @Test
    void calculatesBothCardPricesAndSwitchesBasisWithoutReplacingPlansOrMass() {
        var order = cards(60, "487", rates(STANDARD, List.of(tier(1, "6"))));
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        var actual = planned(result.production());
        var estimate = planned(result.commercial().orElseThrow());
        grid(actual.plan(), "305", 3, 9, 3);
        grid(estimate.plan(), "330", 6, 5, 2);
        assertSame(order, result.request());
        assertSame(order.tariffs(), price(actual).tariffs());
        assertSame(order.tariffs(), price(estimate).tariffs());
        assertSame(actual.plan(), price(actual).plan());
        assertSame(estimate.plan(), price(estimate).plan());
        assertSame(ACTUAL_ROLL, actual.plan().productionMaterial().orElseThrow());
        assertTrue(estimate.plan().productionMaterial().isEmpty());
        var warning = result.rollWidthWarning().orElseThrow();
        assertEquals(COMMERCIAL_ASSUMPTION, warning.code());
        assertEquals(Map.of("assumedWidthMm", "330", "actualWidthMm", "305"), warning.parameters());

        amounts(price(actual).totals(), "120", "2.00", "120");
        amounts(price(estimate).totals(), "100", "1.70", "102");
        var breakdown = price(estimate).breakdown().orElseThrow();
        decimal("20", breakdown.paperRubles());
        decimal("8", breakdown.printingRubles());
        decimal("12", breakdown.laminationRubles());
        decimal("60", breakdown.finishingRubles().get(CUTTING));

        var switched = result.withPriceBasis(COMMERCIAL);
        assertSame(actual, switched.production());
        assertSame(estimate, switched.commercial().orElseThrow());
        assertSame(warning, switched.rollWidthWarning().orElseThrow());
        assertSame(price(actual).totals(), result.selectedTotals().orElseThrow());
        assertSame(price(estimate).totals(), switched.selectedTotals().orElseThrow());
        assertEquals(result.mass(), switched.mass());
        var mass = mass(switched);
        availableMass(mass.paper(), "81");
        availableMass(mass.laminate(), "19.17");
        availableMass(mass.total(), "100.17");
    }

    @Test
    void usesOnlyTheApprovedRotatedFeedForTheSelectableCommercialQuote() {
        var snapshot = tariffs(STANDARD, "10", List.of(tier(1, "1")), List.of(tier(1, "1")), "1");
        var order = request(layout("487", "50", "90"), 60, ROLL, snapshot, PAPER_DENSITY,
                Pricing.Chroma.COLOR_BOTH_SIDES, Map.of(CUTTING, 1), COMMERCIAL);
        var result = calculator(technology(List.of(ROTATED_90), ACTUAL_ROLL)).calculate(order);
        var approved = planned(result.commercial().orElseThrow());
        assertEquals(4, approved.plan().requiredSheets());
        assertEquals(ROTATED_90, approved.plan().lamination().orElseThrow().feedOrientation());
        amounts(result.selectedTotals().orElseThrow(), "112", "1.9", "114");

        var direct = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order, result.production(),
                direct.commercial(), result.rollWidthWarning()));
        var cut = assertInstanceOf(Cutting.Success.class, new LayoutEngine(GEOMETRY).calculateInLaminationBand(
                new Cutting.Request(order.layout(), OptionalInt.of(order.quantity())), d("330"), AS_GIVEN));
        var roll = new RollLaminationEngine.Roll("estimate", d("330"), 125);
        var copied = new OrderCalculator.Plan(cut.layout(), order.quantity(), cut.requiredSheets().orElseThrow(),
                Optional.of(new OrderCalculator.RollPass(roll, MATTE, AS_GIVEN)));
        var price = assertInstanceOf(PricingEngine.Calculated.class,
                new PricingEngine().calculate(order, copied, COMMERCIAL, AUTO)).price();
        amounts(price.totals(), "86", "1.4", "84");
        var replaced = new OrderCalculator.Result(order, result.production(),
                Optional.of(new OrderCalculator.Planned(copied, price)), result.rollWidthWarning());
        assertTrue(replaced.selectedTotals().isEmpty());
        assertTrue(replaced.withPriceBasis(PRODUCTION).selectedTotals().isPresent());
    }

    @Test
    void publicAssemblyCannotRemoveOrReplaceTheWarningOnAnApprovedCommercialPrice() {
        var result = calculator(technology(DIRECT, ACTUAL_ROLL))
                .calculate(cards(60, "487", rates(STANDARD, List.of(tier(1, "6"))))).withPriceBasis(COMMERCIAL);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(result.request(),
                result.production(), result.commercial(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(result.request(),
                result.production(), result.commercial(), Optional.of(forgedWidthWarning())));
        var copy = new OrderCalculator.Result(result.request(), result.production(), result.commercial());
        assertSame(result.rollWidthWarning().orElseThrow(), copy.rollWidthWarning().orElseThrow());
        amounts(copy.selectedTotals().orElseThrow(), "100", "1.7", "102");
    }

    @Test
    void keepsWidthWarningWhenTheTwoRollsNeedTheSameSheetCount() {
        var result = calculator(technology(DIRECT, ACTUAL_ROLL))
                .calculate(cards(1, "487", rates(STANDARD, List.of(tier(1, "6")))));
        assertEquals(1, planned(result.production()).plan().requiredSheets());
        assertEquals(1, planned(result.commercial().orElseThrow()).plan().requiredSheets());
        assertEquals(COMMERCIAL_ASSUMPTION, result.rollWidthWarning().orElseThrow().code());
    }

    private static CalculationIssue forgedWidthWarning() {
        return new CalculationIssue(COMMERCIAL_ASSUMPTION, Optional.of("lamination"),
                Map.of("assumedWidthMm", "340", "actualWidthMm", "300"));
    }

    @Test
    void calculatesSeparateLaminationTiersForSevenHundredCards() {
        var order = cards(700, "487", rates(STANDARD, List.of(tier(10, "6"), tier(25, "7"))));
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        var actual = planned(result.production());
        var estimate = planned(result.commercial().orElseThrow());
        grid(actual.plan(), "305", 3, 9, 26);
        grid(estimate.plan(), "330", 6, 5, 24);
        assertEquals(25, price(actual).breakdown().orElseThrow().laminationTier().orElseThrow().minimumSheets());
        assertEquals(10, price(estimate).breakdown().orElseThrow().laminationTier().orElseThrow().minimumSheets());
        decimal("182", price(actual).breakdown().orElseThrow().laminationRubles());
        decimal("144", price(estimate).breakdown().orElseThrow().laminationRubles());
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,AGENCY,,2,1.5", "PRO,STANDARD,,2,1.5", "PRO,AGENCY,2,2,2"})
    void longSheetCoefficientsArePerPlanAndIndependentOfPriceList(PricingEngine.Mode mode, TariffContext.Type type,
                                                                  String manual, String wide, String narrow) {
        var order = cards(1440, "488", rates(type, List.of(tier(25, "6"), tier(50, "6"))));
        var settings = new PricingEngine.Settings(mode, PricingEngine.LongSheetProfile.DEFAULT,
                Optional.ofNullable(manual).map(DefaultOrderCalculatorTest::d));
        var result = OrderCalculator.forContext(technology(DIRECT, ACTUAL_ROLL), GEOMETRY, settings).calculate(order);
        var estimate = planned(result.commercial().orElseThrow());
        var actual = planned(result.production());
        grid(estimate.plan(), "330", 6, 5, 48);
        grid(actual.plan(), "305", 3, 9, 54);
        var commercialBreakdown = price(estimate).breakdown().orElseThrow();
        var productionBreakdown = price(actual).breakdown().orElseThrow();
        decimal(wide, commercialBreakdown.longSheetMultiplier());
        decimal(narrow, productionBreakdown.longSheetMultiplier());
        assertEquals(type == TariffContext.Type.AGENCY ? 1000 : 30,
                commercialBreakdown.printingTiers().get(COLOR).minimumSheets());
        assertEquals(type == TariffContext.Type.AGENCY ? 1000 : 50,
                productionBreakdown.printingTiers().get(COLOR).minimumSheets());
    }

    @Test
    void keepsBothPlansAndMassWhenTheTariffSnapshotCannotBeRead() {
        var issue = new CalculationIssue(RATE_READ_FAILED, Optional.of("tariffs"), Map.of("priceList", "STANDARD"));
        var result = calculator(technology(DIRECT, ACTUAL_ROLL))
                .calculate(cards(60, "487", new OrderCalculator.UnavailableTariffs(List.of(issue))));
        assertTrue(result.selectedTotals().isEmpty());
        assertTrue(result.withPriceBasis(COMMERCIAL).selectedTotals().isEmpty());
        for (var variant : List.of(result.production(), result.commercial().orElseThrow())) {
            var planned = planned(variant);
            assertEquals(List.of(COMPATIBILITY_LAYOUT), codes(planned.warnings()));
            var price = unpriced(planned, PricingEngine.Failure.DATA_UNAVAILABLE);
            assertEquals(List.of(issue), price.issues());
        }
        availableMass(mass(result).total(), "100.17");
    }

    @Test
    void anUnavailableAppliedTierDoesNotSubstituteTheOtherPrice() {
        var result = calculator(technology(DIRECT, ACTUAL_ROLL))
                .calculate(cards(700, "487", rates(STANDARD, List.of(tier(10, "6"), tier(500, "-1")))));
        var production = planned(result.production());
        assertEquals(26, production.plan().requiredSheets());
        var issues = unpriced(production, PricingEngine.Failure.DATA_UNAVAILABLE).issues();
        assertEquals(List.of(MISSING_RATE), codes(issues));
        assertEquals("25", issues.get(0).parameters().get("tier"));
        assertTrue(result.selectedTotals().isEmpty());
        var estimate = planned(result.commercial().orElseThrow());
        assertSame(price(estimate).totals(), result.withPriceBasis(COMMERCIAL).selectedTotals().orElseThrow());
        availableMass(mass(result).total(), "1168.65");
    }

    @Test
    void confirmedZeroRatesGiveAnAvailableZeroInBothVariants() {
        var zero = tariffs(STANDARD, "0", List.of(tier(1, "0")), List.of(tier(1, "0"), tier(500, "-1")), "0");
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(cards(60, "487", zero));
        amounts(result.selectedTotals().orElseThrow(), "0", "0", "0");
        amounts(result.withPriceBasis(COMMERCIAL).selectedTotals().orElseThrow(), "0", "0", "0");
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,DATA_UNAVAILABLE,ROLL_CATALOG_UNAVAILABLE", "EMPTY,INFEASIBLE,NO_COMPATIBLE_ROLL"})
    void unconfirmedProductionLeavesTheCommercialPriceIndicative(String catalog, ProductionPlanner.FailureKind kind,
                                                                  CalculationIssue.Code code) {
        Optional<List<ProductionPlanner.AvailableRoll>> rows = catalog.equals("UNKNOWN") ? Optional.empty()
                : Optional.of(List.of());
        var result = calculator(new ProductionPlanner.Technology(Optional.of(DIRECT), rows))
                .calculate(cards(60, "487", rates(STANDARD, List.of(tier(1, "6")))));
        noPlan(result.production(), kind, code);
        amounts(price(planned(result.commercial().orElseThrow())).totals(), "100", "1.7", "102");
        assertTrue(result.withPriceBasis(COMMERCIAL).selectedTotals().isEmpty());
        var mass = mass(result);
        availableMass(mass.paper(), "81");
        assertTrue(assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass.total()).reasons()
                .contains(ROLL_COVERAGE_UNCONFIRMED));
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,DATA_UNAVAILABLE,MISSING_SETTING", "EMPTY,INFEASIBLE,FEED_ORIENTATION_UNSUPPORTED"})
    void distinguishesUnknownAndEmptyFeedListsInBothBranches(String feeds, ProductionPlanner.FailureKind kind,
                                                             CalculationIssue.Code code) {
        Optional<List<LayoutInput.Orientation>> directions = feeds.equals("UNKNOWN") ? Optional.empty()
                : Optional.of(List.of());
        var tech = new ProductionPlanner.Technology(directions, Optional.of(List.of(stock(ACTUAL_ROLL))));
        var result = calculator(tech).calculate(cards(60, "487", rates(STANDARD, List.of(tier(1, "6")))));
        noPlan(result.production(), kind, code);
        noPlan(result.commercial().orElseThrow(), kind, code);
        assertTrue(result.selectedTotals().isEmpty());
    }

    @Test
    void retainsBothReasonsWhenIndependentConstraintsMakeProductionImpossible() {
        var order = request(layout("487", "310", "450"), 1, ROLL, rates(STANDARD, List.of(tier(1, "6"))),
                PAPER_DENSITY, Pricing.Chroma.COLOR_ONE_SIDE, Map.of(), COMMERCIAL);
        var result = calculator(technology(DIRECT)).calculate(order);
        noPlan(result.production(), INFEASIBLE, NO_COMPATIBLE_ROLL, DOES_NOT_FIT);
        assertInstanceOf(OrderCalculator.Priced.class, planned(result.commercial().orElseThrow()).price());
        assertTrue(result.selectedTotals().isEmpty());
    }

    @Test
    void usesAuthoritativeWidthWarningAndPreservesBothUnbuiltSpecialBranches() {
        var film = new OrderCalculator.Film(MATTE, 125, Optional.of("actual"));
        var widths = new OrderCalculator.RollWidths(d("330"), d("305"));
        var lamination = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(), widths);
        var tariffs = new OrderCalculator.UnavailableTariffs(List.of(new CalculationIssue(RATE_READ_FAILED,
                Optional.of("tariffs"), Map.of())));
        var order = request(layout("487", "50", "90"), 60, lamination, tariffs, PAPER_DENSITY,
                Pricing.Chroma.COLOR_ONE_SIDE, Map.of(), PRODUCTION);
        var withoutPolicy = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        for (var variant : List.of(withoutPolicy.production(), withoutPolicy.commercial().orElseThrow())) {
            assertEquals("lamination.widthPolicy", noPlan(variant, DATA_UNAVAILABLE, MISSING_SETTING).issues()
                    .get(0).field().orElseThrow());
        }
        assertTrue(withoutPolicy.rollWidthWarning().isEmpty());
        assertTrue(withoutPolicy.withPriceBasis(COMMERCIAL).rollWidthWarning().isEmpty());
        assertTrue(new OrderCalculator.Result(order, withoutPolicy.production(), withoutPolicy.commercial())
                .rollWidthWarning().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order, withoutPolicy.production(),
                withoutPolicy.commercial(), lamination.rollWidthWarning()));

        var approvedTechnology = new ProductionPlanner.Technology(Optional.of(DIRECT),
                Optional.of(List.of(stock(ACTUAL_ROLL))), Map.of(film, widths));
        var withPolicy = calculator(approvedTechnology).calculate(order);
        assertEquals(COMMERCIAL_ASSUMPTION, withPolicy.rollWidthWarning().orElseThrow().code());
        unpriced(planned(withPolicy.production()), PricingEngine.Failure.DATA_UNAVAILABLE);
        unpriced(planned(withPolicy.commercial().orElseThrow()), PricingEngine.Failure.DATA_UNAVAILABLE);

        var noFeeds = new ProductionPlanner.Technology(Optional.of(List.of()), approvedTechnology.rollCatalog(),
                approvedTechnology.specialWidths());
        var failed = calculator(noFeeds).calculate(order);
        noPlan(failed.production(), INFEASIBLE, FEED_ORIENTATION_UNSUPPORTED);
        noPlan(failed.commercial().orElseThrow(), INFEASIBLE, FEED_ORIENTATION_UNSUPPORTED);
        assertEquals(withPolicy.rollWidthWarning(), new OrderCalculator.Result(order, failed.production(),
                failed.commercial()).rollWidthWarning());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order, failed.production(),
                failed.commercial(), Optional.empty()));
    }

    @Test
    void preservesConflictWarningsAlongWithTheChosenPhysicalMaterial() {
        var tech = technology(DIRECT, ACTUAL_ROLL, material("other", "10"), material("other", "20"));
        var result = calculator(tech).calculate(cards(60, "487", rates(STANDARD, List.of(tier(1, "6")))));
        var plan = planned(result.production());
        assertSame(ACTUAL_ROLL, plan.plan().productionMaterial().orElseThrow());
        assertEquals(List.of(CONFLICTING_ROLL_MATERIAL, COMPATIBILITY_LAYOUT), codes(plan.warnings()));
        assertEquals("other", plan.warnings().get(0).parameters().get("materialKey"));
        assertEquals(List.of(COMPATIBILITY_LAYOUT), codes(planned(result.commercial().orElseThrow()).warnings()));
        assertTrue(result.selectedTotals().isPresent());
    }

    @Test
    void massUsesTheCatalogSpecificationInsteadOfAnOutdatedRequestValue() {
        var outdated = material("actual", "100");
        var selection = new OrderCalculator.RollLamination(FILM, Optional.empty(), Optional.of(outdated));
        var order = request(layout("487", "50", "90"), 60, selection, rates(STANDARD, List.of(tier(1, "6"))),
                PAPER_DENSITY, Pricing.Chroma.COLOR_ONE_SIDE, Map.of(), COMMERCIAL);
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        assertSame(ACTUAL_ROLL, planned(result.production()).plan().productionMaterial().orElseThrow());
        availableMass(mass(result).laminate(), "19.17");
        assertEquals(result.mass(), result.withPriceBasis(PRODUCTION).mass());
    }

    @Test
    void missingPaperAndFilmDensitiesAreIndependentOfThePrice() {
        var order = request(layout("487", "50", "90"), 60, ROLL, rates(STANDARD, List.of(tier(1, "6"))),
                Optional.empty(), Pricing.Chroma.COLOR_ONE_SIDE, Map.of(), PRODUCTION);
        var knownFilm = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        assertTrue(knownFilm.selectedTotals().isPresent());
        var firstMass = mass(knownFilm);
        unavailableMass(firstMass.paper(), MISSING_PAPER_DENSITY);
        availableMass(firstMass.laminate(), "19.17");
        unavailableMass(firstMass.total(), MISSING_PAPER_DENSITY);

        var missingFilm = calculator(technology(DIRECT, material("actual", null)));
        var bothMissing = missingFilm.calculate(order);
        assertTrue(bothMissing.selectedTotals().isPresent());
        unavailableMass(mass(bothMissing).total(), MISSING_PAPER_DENSITY, MISSING_AREAL_DENSITY);
        var onlyFilmMissing = missingFilm.calculate(cards(60, "487", rates(STANDARD, List.of(tier(1, "6")))));
        availableMass(mass(onlyFilmMissing).paper(), "81");
        unavailableMass(mass(onlyFilmMissing).total(), MISSING_AREAL_DENSITY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void invalidLaminateDensityLeavesBothPricesAndTheAvailablePaperMass(String density) {
        var result = calculator(technology(DIRECT, material("actual", density)))
                .calculate(cards(60, "487", rates(STANDARD, List.of(tier(1, "6")))));
        var invalid = assertInstanceOf(FinishedOrderMass.InvalidInput.class, result.mass());
        assertEquals("laminateDensity", invalid.issues().get(0).field().orElseThrow());
        availableMass(invalid.paper().orElseThrow(), "81");
        assertTrue(result.selectedTotals().isPresent());
        assertTrue(result.withPriceBasis(COMMERCIAL).selectedTotals().isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void invalidPaperDensityIsVisibleAsInvalidOrderInBothBranches(String density) {
        var order = request(layout("487", "50", "90"), 60, ROLL, rates(STANDARD, List.of(tier(1, "6"))),
                paperDensity(density), Pricing.Chroma.COLOR_ONE_SIDE, Map.of(), PRODUCTION);
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        noPlan(result.production(), INVALID_INPUT, INVALID_VALUE);
        noPlan(result.commercial().orElseThrow(), INVALID_INPUT, INVALID_VALUE);
        assertInstanceOf(FinishedOrderMass.InvalidInput.class, result.mass());
        assertTrue(result.selectedTotals().isEmpty());
        assertTrue(result.rollWidthWarning().isEmpty());
    }

    @Test
    void invalidPricingInputPreservesPlansAndTheirPlanningWarnings() {
        var order = request(layout("487", "50", "90"), 60, ROLL, rates(STANDARD, List.of(tier(1, "6"))),
                PAPER_DENSITY, Pricing.Chroma.COLOR_ONE_SIDE, Map.of(CUTTING, 2), PRODUCTION);
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        for (var variant : List.of(result.production(), result.commercial().orElseThrow())) {
            var planned = planned(variant);
            assertEquals(List.of(COMPATIBILITY_LAYOUT), codes(planned.warnings()));
            var issues = unpriced(planned, PricingEngine.Failure.INVALID_INPUT).issues();
            assertEquals(List.of(INVALID_VALUE), codes(issues));
            assertEquals("operations.CUTTING", issues.get(0).field().orElseThrow());
        }
        assertTrue(result.selectedTotals().isEmpty());
        availableMass(mass(result).total(), "100.17");
    }

    @ParameterizedTest
    @CsvSource({"300,24,13,312", "100,27,4,108", "90,27,4,108", "120,27,5,135",
            "135,27,5,0", "270,27,10,0"})
    void fullYieldUsesOnlyTheOriginalProductionSheets(int ordered, int capacity, int sheets, int full) {
        var order = capacity == 24 ? ordinaryFullYieldOrder(ordered, "450", "0.5")
                : cards(ordered, "487", rates(STANDARD, List.of(tier(1, "6"))));
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        var original = planned(result.production()).plan();
        assertSame(order, result.request());
        assertEquals(ordered, original.quantity());
        assertEquals(capacity, original.layout().capacity());
        assertEquals(sheets, original.requiredSheets());
        if (ordered == 90) {
            var commercial = planned(result.commercial().orElseThrow()).plan();
            assertEquals(30, commercial.layout().capacity());
            assertEquals(3, commercial.requiredSheets());
        }
        assertSame(result.fullYield(), result.withPriceBasis(COMMERCIAL).fullYield());
        if (full == 0) {
            assertTrue(result.fullYield().isEmpty());
            return;
        }

        var quote = fullQuote(result);
        var plan = quote.production().plan();
        assertEquals(full, quote.quantity());
        assertEquals(full - ordered, quote.additionalQuantity());
        assertSame(original.layout(), plan.layout());
        assertEquals(sheets, plan.requiredSheets());
        assertEquals(original.productionMaterial(), plan.productionMaterial());
        assertEquals(original.lamination().map(RollLaminationEngine.Plan::band),
                plan.lamination().map(RollLaminationEngine.Plan::band));
        assertSame(order.tariffs(), price(quote.production()).tariffs());
        decimal(Integer.toString(full), price(quote.production()).breakdown().orElseThrow().finishingRubles().get(CUTTING));
        if (capacity == 24) {
            assertTrue(result.commercial().isEmpty());
        } else {
            var roll = plan.lamination().orElseThrow();
            decimal("305", roll.roll().widthMm());
            var coverage = roll.products().orElseThrow();
            assertEquals(capacity, coverage.fullyCoveredPositionsPerSheet());
            decimal(Integer.toString(full * 9000), coverage.finishedAreaBothSidesMm2().orElseThrow());
        }
    }

    @Test
    void fullYieldRepricesAndUsesExistingRoundingEvenWhenTheFinalTotalFalls() {
        var result = calculator(UNKNOWN).calculate(ordinaryFullYieldOrder(300, "450", "5.77"));
        var quote = fullQuote(result);
        var original = price(planned(result.production()));
        var expanded = price(quote.production());
        amounts(original.totals(), "375.01", "1.3", "390");
        amounts(expanded.totals(), "387.01", "1.2", "374.4");
        decimal("75.01", expanded.breakdown().orElseThrow().paperRubles());
        availableMass(mass(result).total(), "405");
        availableMass(assertInstanceOf(FinishedOrderMass.Calculated.class, quote.mass()).total(), "421.2");
        var other = calculator(UNKNOWN).calculate(result.request());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(result.request(),
                other.production(), result.commercial(), result.rollWidthWarning(), result.fullYield()));
    }

    @Test
    void fullYieldRejectsRepricedOriginalEvenWithTheSameProductionPlan() {
        var order = ordinaryFullYieldOrder(100, "650", "10");
        var twice = new PricingEngine.Settings(PricingEngine.Mode.PRO, PricingEngine.LongSheetProfile.DEFAULT,
                Optional.of(d("2")));
        var original = OrderCalculator.forContext(UNKNOWN, GEOMETRY, twice).calculate(order);
        var production = planned(original.production());
        assertEquals(3, production.plan().requiredSheets());
        var full = fullQuote(original);
        assertEquals(108, full.quantity());
        decimal("2", price(full.production()).breakdown().orElseThrow().longSheetMultiplier());

        var thrice = new PricingEngine.Settings(PricingEngine.Mode.PRO, PricingEngine.LongSheetProfile.DEFAULT,
                Optional.of(d("3")));
        var repriced = new PricingEngine().calculate(order, production.plan(), PRODUCTION, thrice).price();
        var replacement = new OrderCalculator.Planned(production.plan(), repriced, production.warnings());
        assertSame(production.plan(), replacement.plan());
        assertSame(order.tariffs(), price(replacement).tariffs());
        decimal("3", price(replacement).breakdown().orElseThrow().longSheetMultiplier());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order, replacement,
                original.commercial(), original.rollWidthWarning(), original.fullYield()));

        var switched = original.withPriceBasis(COMMERCIAL);
        assertSame(original.production(), switched.production());
        assertSame(original.fullYield(), switched.fullYield());
        assertSame(original.selectedTotals().orElseThrow(),
                switched.withPriceBasis(PRODUCTION).selectedTotals().orElseThrow());
    }

    @Test
    void massRejectsUnlaminatedPlanForLaminatedRequestEvenWithKnownMaterialDensity() {
        var original = calculator(UNKNOWN).calculate(ordinaryFullYieldOrder(100, "487", "10"));
        var confirmedRoll = new OrderCalculator.RollLamination(FILM, Optional.empty(), Optional.of(ACTUAL_ROLL));
        var order = request(original.request().layout(), 100, confirmedRoll, rates(STANDARD, List.of(tier(1, "6"))),
                PAPER_DENSITY, Pricing.Chroma.NO_PRINTING, Map.of(CUTTING, 1), PRODUCTION);
        var unlaminated = new OrderCalculator.Planned(planned(original.production()).plan(),
                new OrderCalculator.Unpriced(List.of(new CalculationIssue(MISSING_RATE, Optional.empty(), Map.of()))));
        assertTrue(unlaminated.plan().lamination().isEmpty());

        assertThrows(IllegalArgumentException.class, () -> OrderCalculator.massFor(order, unlaminated));
    }

    @Test
    void fullYieldKeepsPlanAndMassWhenPriceIsUnavailableAndIgnoresCommercialOnlyPlans() {
        var snapshot = new OrderCalculator.UnavailableTariffs(List.of(
                new CalculationIssue(RATE_READ_FAILED, Optional.empty(), Map.of())));
        var order = cards(100, "487", snapshot);
        var result = calculator(technology(DIRECT, ACTUAL_ROLL)).calculate(order);
        var quote = fullQuote(result);
        assertEquals(108, quote.quantity());
        unpriced(quote.production(), PricingEngine.Failure.DATA_UNAVAILABLE);
        availableMass(assertInstanceOf(FinishedOrderMass.Calculated.class, quote.mass()).total(), "180.306");

        var commercialOnly = calculator(technology(DIRECT)).calculate(order);
        assertInstanceOf(OrderCalculator.NoPlan.class, commercialOnly.production());
        assertInstanceOf(OrderCalculator.Planned.class, commercialOnly.commercial().orElseThrow());
        assertTrue(commercialOnly.fullYield().isEmpty());
    }

    @Test
    void fullYieldQuantityLimitLeavesOriginalQuoteIntact() {
        var calculator = calculator(UNKNOWN);
        var accepted = calculator.calculate(ordinaryFullYieldOrder(2147483617, "450", "1"));
        assertEquals(2147483640, fullQuote(accepted).quantity());
        var oversized = calculator.calculate(ordinaryFullYieldOrder(Integer.MAX_VALUE, "450", "1"));
        assertEquals(FullYield.Unavailable.QUANTITY_LIMIT_EXCEEDED, oversized.fullYield().orElseThrow().outcome());
        assertEquals(Integer.MAX_VALUE, oversized.request().quantity());
        assertTrue(oversized.selectedTotals().isPresent());
    }

    private static OrderCalculator.Request ordinaryFullYieldOrder(int quantity, String height, String paper) {
        var rates = new TariffContext(STANDARD, rate("paper", paper), Map.of(), List.of(),
                Map.of(CUTTING, rate("cut", "1")),
                Optional.of(new TariffContext.Selection(SELECTION.paper(), Optional.empty())));
        return request(layout(height, "50", "90"), quantity, new OrderCalculator.NoLamination(),
                new OrderCalculator.AvailableTariffs(rates, Optional.empty()), PAPER_DENSITY,
                Pricing.Chroma.NO_PRINTING, Map.of(CUTTING, 1), PRODUCTION);
    }

    private static FullYield.Calculated fullQuote(OrderCalculator.Result result) {
        return assertInstanceOf(FullYield.Calculated.class, result.fullYield().orElseThrow().outcome());
    }

    private static OrderCalculator calculator(ProductionPlanner.Technology technology) {
        return OrderCalculator.forContext(technology, GEOMETRY, AUTO);
    }

    private static OrderCalculator.Request cards(int quantity, String height, OrderCalculator.TariffSnapshot snapshot) {
        return request(layout(height, "50", "90"), quantity, ROLL, snapshot, PAPER_DENSITY,
                Pricing.Chroma.COLOR_ONE_SIDE, Map.of(CUTTING, 1), PRODUCTION);
    }

    private static OrderCalculator.Request request(LayoutInput layout, int quantity, OrderCalculator.Lamination lamination,
                                                   OrderCalculator.TariffSnapshot snapshot,
                                                   Optional<FinishedOrderMass.PaperDensity> paperDensity,
                                                   Pricing.Chroma chroma, Map<Pricing.Operation, Integer> operations,
                                                   Pricing.PriceBasis basis) {
        return new OrderCalculator.Request(layout, quantity, "paper", paperDensity, chroma, lamination,
                operations, snapshot, Optional.empty(), basis);
    }

    private static OrderCalculator.AvailableTariffs rates(TariffContext.Type type, List<TariffContext.Tier> lamination) {
        var printing = new ArrayList<TariffContext.Tier>();
        for (int step : List.of(1, 5, 10, 20, 30, 50, 100, 200, 300, 500, 1000)) {
            printing.add(tier(step, "4"));
        }
        return tariffs(type, "10", printing, lamination, "1");
    }

    private static OrderCalculator.AvailableTariffs tariffs(TariffContext.Type type, String paper,
                                                            List<TariffContext.Tier> print, List<TariffContext.Tier> laminate,
                                                            String cut) {
        return new OrderCalculator.AvailableTariffs(new TariffContext(type, rate("paper", paper), Map.of(COLOR, print),
                laminate, Map.of(CUTTING, rate("cut", cut)), Optional.of(SELECTION)), Optional.of(FILM));
    }

    private static LayoutInput layout(String height, String productWidth, String productHeight) {
        var zero = BigDecimal.ZERO;
        var edge = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        return new LayoutInput(new LayoutInput.SheetSize(d("324"), d(height)),
                new LayoutInput.ProductSize(d(productWidth), d(productHeight)),
                new LayoutInput.Settings(edge, edge, edge, d("2.5"), Set.of(AS_GIVEN), Set.of(AS_GIVEN, ROTATED_90)));
    }

    private static Optional<FinishedOrderMass.PaperDensity> paperDensity(String density) {
        return Optional.of(new FinishedOrderMass.PaperDensity(d(density), CONFIRMED));
    }

    private static LaminateSpecification material(String key, String density) {
        var measurement = Optional.ofNullable(density)
                .map(value -> new LaminateSpecification.ArealDensity(d(value), "synthetic", CONFIRMED));
        return new LaminateSpecification(new RollLaminationEngine.Roll(key, d("305"), 125), Optional.empty(),
                Optional.empty(), key, d("100"), MATTE, measurement);
    }

    private static ProductionPlanner.AvailableRoll stock(LaminateSpecification material) {
        return new ProductionPlanner.AvailableRoll(material, 0);
    }

    private static ProductionPlanner.Technology technology(List<LayoutInput.Orientation> feeds,
                                                            LaminateSpecification... materials) {
        return new ProductionPlanner.Technology(Optional.of(feeds),
                Optional.of(List.of(materials).stream().map(DefaultOrderCalculatorTest::stock).toList()));
    }

    private static OrderCalculator.Planned planned(OrderCalculator.Variant variant) {
        return assertInstanceOf(OrderCalculator.Planned.class, variant);
    }

    private static OrderCalculator.Priced price(OrderCalculator.Planned variant) {
        return assertInstanceOf(OrderCalculator.Priced.class, variant.price());
    }

    private static OrderCalculator.Unpriced unpriced(OrderCalculator.Planned variant, PricingEngine.Failure kind) {
        var price = assertInstanceOf(OrderCalculator.Unpriced.class, variant.price());
        assertEquals(Optional.of(kind), price.failureKind());
        return price;
    }

    private static OrderCalculator.NoPlan noPlan(OrderCalculator.Variant variant, ProductionPlanner.FailureKind kind,
                                                CalculationIssue.Code... expectedCodes) {
        var failure = assertInstanceOf(OrderCalculator.NoPlan.class, variant);
        assertEquals(Optional.of(kind), failure.failureKind());
        assertEquals(List.of(expectedCodes), codes(failure.issues()));
        return failure;
    }

    private static FinishedOrderMass.Calculated mass(OrderCalculator.Result result) {
        return assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
    }

    private static void availableMass(FinishedOrderMass.Measurement measurement, String grams) {
        var available = assertInstanceOf(FinishedOrderMass.Available.class, measurement);
        assertEquals(CONFIRMED, available.densityStatus());
        decimal(grams, available.grams());
    }

    private static void unavailableMass(FinishedOrderMass.Measurement measurement,
                                        FinishedOrderMass.UnavailableReason... reasons) {
        assertEquals(List.of(reasons), assertInstanceOf(FinishedOrderMass.DataUnavailable.class, measurement).reasons());
    }

    private static List<CalculationIssue.Code> codes(List<CalculationIssue> issues) {
        return issues.stream().map(CalculationIssue::code).toList();
    }

    private static void grid(OrderCalculator.Plan plan, String width, int columns, int rows, int sheets) {
        decimal(width, plan.lamination().orElseThrow().roll().widthMm());
        assertEquals(columns, plan.layout().columns());
        assertEquals(rows, plan.layout().rows());
        assertEquals(sheets, plan.requiredSheets());
    }

    private static void amounts(Pricing.PriceTotals totals, String raw, String unit, String total) {
        decimal(raw, totals.rawTotalRubles());
        decimal(unit, totals.pricePerProductRubles());
        decimal(total, totals.totalRubles());
    }

    private static TariffContext.Tier tier(int sheets, String value) {
        return new TariffContext.Tier(sheets, rate("tier:" + sheets, value));
    }

    private static TariffContext.Rate rate(String key, String value) {
        return new TariffContext.Rate(key, d(value));
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static void decimal(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), () -> expected + " != " + actual.toPlainString());
    }
}
