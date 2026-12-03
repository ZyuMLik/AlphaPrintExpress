package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.Operation.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.COMMERCIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.PRODUCTION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine.Failure.DATA_UNAVAILABLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine.Failure.INVALID_INPUT;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.COLOR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.MONOCHROME;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.AGENCY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.STANDARD;
import static org.junit.jupiter.api.Assertions.*;

class PricingEngineTest {
    private static final PricingEngine ENGINE = new PricingEngine();
    private static final OrderCalculator.Film FILM = new OrderCalculator.Film(MATTE, 125);
    private static final OrderCalculator.RollLamination ROLL =
            new OrderCalculator.RollLamination(FILM, Optional.empty(), Optional.empty());
    private static final PricingEngine.LongSheetProfile DEFAULT = PricingEngine.LongSheetProfile.DEFAULT;
    private static final PricingEngine.Settings AUTO = new PricingEngine.Settings(PricingEngine.Mode.STANDARD, DEFAULT, Optional.empty());
    private static final int[] PRINT = {1, 5, 10, 20, 30, 50, 100, 200, 300, 500, 1000};
    private static final int[] LAMINATION = {1, 10, 25, 50, 100, 250, 500};
    private static final Pricing.Paper PAPER = new Pricing.Paper("test:paper", 300);
    private static final TariffContext.FilmSelection FILM_TARIFF = new TariffContext.FilmSelection("Матовая рулонная", 125);

    @Test
    void pricesBothRealControlPlansAndBindsEachPriceToItsOrderAndPlan() {
        var order = cards(60, "487", rates(STANDARD, true), Map.of(CUTTING, 1));
        var planner = planCards(order);
        var commercialPlan = planned(planner.commercial().orElseThrow());
        var productionPlan = planned(planner.production());
        var commercial = price(order, commercialPlan, COMMERCIAL, AUTO);
        var production = price(order, productionPlan, PRODUCTION, AUTO);
        assertEquals(6, commercialPlan.layout().columns());
        assertEquals(5, commercialPlan.layout().rows());
        assertEquals(3, productionPlan.layout().columns());
        assertEquals(9, productionPlan.layout().rows());
        assertEquals(2, commercialPlan.requiredSheets());
        assertEquals(3, productionPlan.requiredSheets());
        amounts(commercial, "20", "8", "12", "60", "100", "1.7", "102");
        amounts(production, "30", "12", "18", "60", "120", "2.0", "120");
        assertSame(order.tariffs(), commercial.price().tariffs());
        assertSame(order.tariffs(), production.price().tariffs());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Planned(commercialPlan, production.price()));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Priced(productionPlan,
                production.price().tariffs(), production.price().totals()));
        var productionVariant = new OrderCalculator.Planned(productionPlan, production.price());
        var commercialVariant = new OrderCalculator.Planned(commercialPlan, commercial.price());
        var booked = new OrderCalculator.Result(order, productionVariant, Optional.of(commercialVariant));
        assertEquals(Optional.of(production.price().totals()), booked.selectedTotals());
        var selectCommercial = new OrderCalculator.Request(order.layout(), order.quantity(), order.paperTariffPositionKey(),
                order.paperDensity(), order.chroma(), order.lamination(), order.operationsPerProduct(), order.tariffs(),
                order.longSheetRule(), COMMERCIAL);
        var selection = new OrderCalculator.Result(selectCommercial, productionVariant, Optional.of(commercialVariant));
        assertEquals(Optional.of(commercial.price().totals()), selection.selectedTotals());
        assertSame(productionPlan, assertInstanceOf(OrderCalculator.Planned.class, selection.production()).plan());
        var indicative = new OrderCalculator.Result(order, new OrderCalculator.NoPlan(List.of(problem(DOES_NOT_FIT))),
                Optional.of(commercialVariant));
        assertTrue(indicative.selectedTotals().isEmpty());
        var changed = cards(60, "487", (OrderCalculator.AvailableTariffs) order.tariffs(), Map.of(CUTTING, 0));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(changed, productionVariant,
                Optional.of(commercialVariant)));
        assertRejected(ENGINE.calculate(order, commercialPlan, PRODUCTION, AUTO), INVALID_INPUT, INVALID_VALUE);
    }

    @Test
    void onlyTheApprovedRotatedCommercialPlanCanSelectTheAuditPrice() {
        var order = auditOrder();
        var planner = new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0);
        var result = planner.plan(order, technology(List.of(ROTATED_90)));
        var production = quotedVariant(order, planned(result.production()), PRODUCTION);
        var commercialPlan = planned(result.commercial().orElseThrow());
        var commercial = quotedVariant(order, commercialPlan, COMMERCIAL);
        assertEquals(ROTATED_90, commercialPlan.lamination().orElseThrow().feedOrientation());
        assertEquals(4, commercialPlan.requiredSheets());
        dec("114", new OrderCalculator.Result(order, production, Optional.of(commercial))
                .selectedTotals().orElseThrow().totalRubles());

        var cutting = new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0);
        var direct = assertInstanceOf(Cutting.Success.class, cutting.calculateInLaminationBand(
                new Cutting.Request(order.layout(), OptionalInt.of(order.quantity())), d("330"), AS_GIVEN));
        var conditionalRoll = new RollLaminationEngine.Roll("estimate", d("330"), 125);
        var manualPlan = new OrderCalculator.Plan(direct.layout(), order.quantity(), direct.requiredSheets().orElseThrow(),
                Optional.of(new OrderCalculator.RollPass(conditionalRoll, MATTE, AS_GIVEN)));
        assertEquals(2, manualPlan.requiredSheets());
        var estimatePrice = price(order, manualPlan, COMMERCIAL, AUTO).price();
        dec("84", estimatePrice.totals().totalRubles());
        var estimate = new OrderCalculator.Planned(manualPlan, estimatePrice);
        var substituted = new OrderCalculator.Result(order, production, Optional.of(estimate));
        assertTrue(substituted.selectedTotals().isEmpty());
        assertSame(estimate, substituted.commercial().orElseThrow());
        assertSame(production, substituted.production());

        var onlyIndicative = new PricingEngine.Settings(PricingEngine.Mode.PRO, DEFAULT, Optional.of(d("2")));
        var alternativeEstimate = new OrderCalculator.Planned(manualPlan,
                price(order, manualPlan, COMMERCIAL, onlyIndicative).price());
        var actualOrder = choose(order, PRODUCTION);
        var reselected = new OrderCalculator.Result(actualOrder, production, Optional.of(alternativeEstimate));
        assertSame(production.plan(), assertInstanceOf(OrderCalculator.Planned.class, reselected.production()).plan());
        assertEquals(Optional.of(assertInstanceOf(OrderCalculator.Priced.class, production.price()).totals()),
                reselected.selectedTotals());
    }

    @Test
    void copyingEveryPublicCommercialPlanFieldDoesNotPreserveItsApproval() {
        var order = auditOrder();
        var planner = new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0);
        var result = planner.plan(order, technology(List.of(ROTATED_90)));
        var production = quotedVariant(order, planned(result.production()), PRODUCTION);
        var commercial = planned(result.commercial().orElseThrow());
        var pass = commercial.lamination().orElseThrow();
        var copy = new OrderCalculator.Plan(commercial.layout(), commercial.quantity(), commercial.requiredSheets(),
                Optional.of(new OrderCalculator.RollPass(pass.roll(), MATTE, pass.feedOrientation())),
                commercial.productionMaterial());
        var wrapped = new ProductionPlanner.Planned(copy, copy.productionMaterial(), List.of());
        var fabricated = new ProductionPlanner.Result(result.production(), Optional.of(wrapped), result.rollWidthWarning());
        var copied = quotedVariant(order, planned(fabricated.commercial().orElseThrow()), COMMERCIAL);
        dec("114", assertInstanceOf(OrderCalculator.Priced.class, copied.price()).totals().totalRubles());
        assertTrue(new OrderCalculator.Result(order, production, Optional.of(copied)).selectedTotals().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Planned(copy,
                price(order, commercial, COMMERCIAL, AUTO).price()));

        var wrongWidth = new OrderCalculator.Plan(commercial.layout(), commercial.quantity(), commercial.requiredSheets(),
                Optional.of(new OrderCalculator.RollPass(new RollLaminationEngine.Roll("wrong", d("331"), 125),
                        MATTE, pass.feedOrientation())));
        assertRejected(ENGINE.calculate(order, wrongWidth, COMMERCIAL, AUTO), INVALID_INPUT, INVALID_VALUE);
    }

    @Test
    void approvedVariantsCannotBeCombinedAcrossTechnologyOrGeometryProfiles() {
        var order = auditOrder();
        var planner = new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0);
        var rotated = technology(List.of(ROTATED_90));
        var approved = planner.plan(order, rotated);
        var production = quotedVariant(order, planned(approved.production()), PRODUCTION);
        var sameSnapshot = planner.plan(order, rotated);
        var approvedCommercial = quotedVariant(order, planned(sameSnapshot.commercial().orElseThrow()), COMMERCIAL);
        dec("114", new OrderCalculator.Result(order, production, Optional.of(approvedCommercial))
                .selectedTotals().orElseThrow().totalRubles());

        var otherFeed = planner.plan(order, technology(List.of(AS_GIVEN)));
        var otherProfile = new ProductionPlanner(new CompatibilityProfile(d("6"), d("7.5"))).plan(order, rotated);
        var equalButDistinct = new ProductionPlanner.Technology(rotated.laminationFeeds(), rotated.rollCatalog(),
                rotated.specialWidths());
        assertEquals(rotated, equalButDistinct);
        for (var different : List.of(otherFeed, otherProfile, planner.plan(order, equalButDistinct))) {
            var otherCommercial = different.commercial().orElseThrow();
            var variant = quotedVariant(order, planned(otherCommercial), COMMERCIAL);
            assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order, production,
                    Optional.of(variant)));
            assertThrows(IllegalArgumentException.class, () -> new ProductionPlanner.Result(approved.production(),
                    Optional.of(otherCommercial), approved.rollWidthWarning()));
        }
    }

    @Test
    void commercialApprovalCannotTransferToAnotherOrderEvenIfGeometryStillFits() {
        var order = auditOrder();
        var planner = new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0);
        var technology = technology(List.of(ROTATED_90));
        var plan = planned(planner.plan(order, technology).commercial().orElseThrow());
        var quote = quotedVariant(order, plan, COMMERCIAL);
        var changed = new OrderCalculator.Request(order.layout(), order.quantity(), order.paperTariffPositionKey(),
                order.paperDensity(), order.chroma(), order.lamination(), Map.of(CUTTING, 0), order.tariffs(),
                order.longSheetRule(), COMMERCIAL);
        var newProduction = quotedVariant(changed, planned(planner.plan(changed, technology).production()), PRODUCTION);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(changed, newProduction,
                Optional.of(quote)));
        var newEstimate = quotedVariant(changed, plan, COMMERCIAL);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(changed, newProduction,
                Optional.of(newEstimate)));
    }

    @ParameterizedTest
    @CsvSource({"0", "7.4"})
    void manualTotalsStayInformationalEvenWithPositiveRatesAndAnOrdinaryPlan(String total) {
        var bound = rates(STANDARD, false).rates();
        var unbound = new TariffContext(STANDARD, bound.paperPerSheet(), bound.printing(), List.of(), Map.of());
        var tariffs = new OrderCalculator.AvailableTariffs(unbound, Optional.empty());
        var order = single(1, "324", "487", tariffs, Pricing.Chroma.COLOR_ONE_SIDE, Map.of());
        var plan = singlePlan(order);
        var totals = new Pricing.PriceTotals(d(total), d(total), d(total));
        var handEntered = new OrderCalculator.Priced(plan, tariffs, totals);
        var result = new OrderCalculator.Result(order, new OrderCalculator.Planned(plan, handEntered), Optional.empty());

        assertSame(totals, handEntered.totals());
        assertTrue(result.selectedTotals().isEmpty());
        assertRejected(ENGINE.calculate(order, plan, PRODUCTION, AUTO), DATA_UNAVAILABLE, MISSING_RATE);
    }

    @Test
    void confirmedPriceCannotBeMovedToASeparateEqualTariffSnapshot() {
        var tariffs = rates(STANDARD, false);
        var order = single(1, "324", "487", tariffs, Pricing.Chroma.COLOR_ONE_SIDE, Map.of());
        var plan = singlePlan(order);
        var priced = price(order, plan, PRODUCTION, AUTO).price();
        var distinct = new OrderCalculator.AvailableTariffs(tariffs.rates(), tariffs.film());
        var other = single(1, "324", "487", distinct, Pricing.Chroma.COLOR_ONE_SIDE, Map.of());
        assertEquals(order.tariffs(), other.tariffs());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(other,
                new OrderCalculator.Planned(plan, priced), Optional.empty()));
        dec("14", new OrderCalculator.Result(order, new OrderCalculator.Planned(plan, priced), Optional.empty())
                .selectedTotals().orElseThrow().totalRubles());
    }

    @ParameterizedTest
    @CsvSource({"EMPTY", "UNKNOWN", "WRONG_ROLL", "NO_FEED"})
    void aHandBuiltPlanAndPlannerOutcomeCannotReplaceMissingProductionApproval(String technologyState) {
        var order = cards(60, "487", rates(STANDARD, true), Map.of());
        var reference = planned(planCards(order).production());
        var pass = new OrderCalculator.RollPass(roll(), MATTE, AS_GIVEN);
        var differentRoll = new RollLaminationEngine.Roll("other-roll", d("330"), 125);
        var differentMaterial = new LaminateSpecification(differentRoll, Optional.empty(), Optional.empty(),
                "other", d("10"), MATTE, Optional.empty());
        var actualRolls = switch (technologyState) {
            case "EMPTY" -> Optional.of(List.<ProductionPlanner.AvailableRoll>of());
            case "UNKNOWN" -> Optional.<List<ProductionPlanner.AvailableRoll>>empty();
            case "WRONG_ROLL" -> Optional.of(List.of(new ProductionPlanner.AvailableRoll(differentMaterial, 0)));
            case "NO_FEED" -> Optional.of(List.of(new ProductionPlanner.AvailableRoll(
                    reference.productionMaterial().orElseThrow(), 0)));
            default -> throw new AssertionError(technologyState);
        };
        var feeds = technologyState.equals("NO_FEED") ? List.<LayoutInput.Orientation>of() : List.of(AS_GIVEN);
        var technology = new ProductionPlanner.Technology(Optional.of(feeds), actualRolls);
        var real = new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0).plan(order, technology);
        assertInstanceOf(ProductionPlanner.Failed.class, real.production());
        var copy = new OrderCalculator.Plan(reference.layout(), order.quantity(), reference.requiredSheets(),
                Optional.of(pass), reference.productionMaterial());
        var fabricated = new ProductionPlanner.Planned(copy, reference.productionMaterial(), List.of());
        var forged = new ProductionPlanner.Result(fabricated, real.commercial(), real.rollWidthWarning());
        assertRejected(ENGINE.calculate(order, planned(forged.production()), PRODUCTION, AUTO),
                INVALID_INPUT, UNCONFIRMED_PRODUCTION_PLAN);

        if (real.commercial().orElseThrow() instanceof ProductionPlanner.Planned commercial) {
            var quote = price(order, commercial.plan(), COMMERCIAL, AUTO).price();
            var selectCommercial = new OrderCalculator.Request(order.layout(), order.quantity(), order.paperTariffPositionKey(),
                    order.paperDensity(), order.chroma(), order.lamination(), order.operationsPerProduct(), order.tariffs(),
                    order.longSheetRule(), COMMERCIAL);
            var estimate = new OrderCalculator.Planned(commercial.plan(), quote);
            var failed = assertInstanceOf(ProductionPlanner.Failed.class, real.production());
            assertTrue(new OrderCalculator.Result(selectCommercial, new OrderCalculator.NoPlan(failed.issues()),
                    Optional.of(estimate)).selectedTotals().isEmpty());
            var unconfirmed = new OrderCalculator.Unpriced(List.of(problem(UNCONFIRMED_PRODUCTION_PLAN)));
            assertTrue(new OrderCalculator.Result(selectCommercial, new OrderCalculator.Planned(copy, unconfirmed),
                    Optional.of(estimate)).selectedTotals().isEmpty());
        }
    }

    @Test
    void coveredGeometryNeedsTheApprovedSpecificationAndTheSameOrder() {
        var tariffs = rates(STANDARD, true);
        var order = cards(60, "487", tariffs, Map.of());
        var genuine = planned(planCards(order).production());
        var pass = new OrderCalculator.RollPass(roll(), MATTE, AS_GIVEN);
        var withoutSpecification = new OrderCalculator.Plan(genuine.layout(), order.quantity(), genuine.requiredSheets(),
                Optional.of(pass));
        assertRejected(ENGINE.calculate(order, withoutSpecification, PRODUCTION, AUTO),
                INVALID_INPUT, UNCONFIRMED_PRODUCTION_PLAN);
        var wrongMaterial = new LaminateSpecification(
                new RollLaminationEngine.Roll("wrong-material", d("305"), 125), Optional.empty(), Optional.empty(),
                "other", d("10"), MATTE, Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Plan(genuine.layout(), order.quantity(),
                genuine.requiredSheets(), Optional.of(pass), Optional.of(wrongMaterial)));
        var changed = cards(60, "487", tariffs, Map.of(CUTTING, 1));
        assertRejected(ENGINE.calculate(changed, genuine, PRODUCTION, AUTO), INVALID_INPUT, UNCONFIRMED_PRODUCTION_PLAN);
        assertSame(genuine, price(order, genuine, PRODUCTION, AUTO).price().plan());
    }

    @ParameterizedTest
    @MethodSource("tierCases")
    void appliesEachExactBoundaryIndependentlyOfImpressions(int sheets, int step, boolean lamination,
                                                           TariffContext.Type type) {
        var order = single(sheets, "324", "487", rates(type, lamination), Pricing.Chroma.COLOR_AND_MONO, Map.of());
        var result = price(order, singlePlan(order), PRODUCTION, AUTO);
        if (lamination) {
            assertEquals(step, result.breakdown().laminationTier().orElseThrow().minimumSheets());
            dec(Integer.toString(sheets * 6), result.breakdown().laminationRubles());
        } else {
            assertTrue(result.breakdown().laminationTier().isEmpty());
            dec("0", result.breakdown().laminationRubles());
        }
        int expectedPrint = type == AGENCY ? 1000 : lamination ? expectedPrint(sheets) : step;
        assertEquals(expectedPrint, result.breakdown().printingTiers().get(COLOR).minimumSheets());
        assertEquals(expectedPrint, result.breakdown().printingTiers().get(MONOCHROME).minimumSheets());
    }

    static Stream<Arguments> tierCases() {
        return Stream.concat(boundaries(PRINT, false, STANDARD),
                Stream.concat(boundaries(LAMINATION, true, STANDARD), boundaries(LAMINATION, true, AGENCY)));
    }

    private static Stream<Arguments> boundaries(int[] tiers, boolean laminate, TariffContext.Type type) {
        var result = new ArrayList<Arguments>();
        result.add(Arguments.of(1, 1, laminate, type));
        for (int i = 1; i < tiers.length; i++) {
            result.add(Arguments.of(tiers[i] - 1, tiers[i - 1], laminate, type));
            result.add(Arguments.of(tiers[i], tiers[i], laminate, type));
            result.add(Arguments.of(tiers[i] + 1, tiers[i], laminate, type));
        }
        return result.stream();
    }

    @ParameterizedTest
    @CsvSource({"COLOR_ONE_SIDE,4", "COLOR_BOTH_SIDES,8", "COLOR_AND_MONO,7", "MONO_ONE_SIDE,3", "MONO_BOTH_SIDES,6", "NO_PRINTING,0"})
    void chargesOnlyTheImpressionsRequiredByChroma(Pricing.Chroma chroma, String expected) {
        var order = single(1, "324", "487", rates(STANDARD, false), chroma, Map.of());
        dec(expected, price(order, singlePlan(order), PRODUCTION, AUTO).breakdown().printingRubles());
    }

    @ParameterizedTest
    @CsvSource({"487,487,49,1", "488,487,49,2", "487,488,50,2", "488,488,50,2",
            "488,487,51,1.5", "488,488,1000,1.5"})
    void appliesAutomaticLongSheetRuleInBothModesAndPriceLists(String w, String h, int sheets, String expected) {
        for (var type : TariffContext.Type.values()) {
            var order = single(sheets, w, h, rates(type, true), Pricing.Chroma.COLOR_ONE_SIDE, Map.of(CUTTING, 1));
            var plan = singlePlan(order);
            for (var mode : PricingEngine.Mode.values()) {
                var quote = price(order, plan, PRODUCTION, new PricingEngine.Settings(mode, DEFAULT, Optional.empty()));
                var multiplier = new BigDecimal(expected);
                dec(expected, quote.breakdown().longSheetMultiplier());
                dec(multiplier.multiply(BigDecimal.valueOf(10L * sheets)).toPlainString(), quote.breakdown().paperRubles());
                dec(multiplier.multiply(BigDecimal.valueOf(4L * sheets)).toPlainString(), quote.breakdown().printingRubles());
                dec(multiplier.multiply(BigDecimal.valueOf(6L * sheets)).toPlainString(), quote.breakdown().laminationRubles());
                dec(Integer.toString(sheets), quote.breakdown().finishingRubles().get(CUTTING));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"487,51,false,1", "488,50,false,2", "488,51,false,1.5",
            "487,51,true,1", "488,50,true,2", "488,51,true,1.5"})
    void longSheetPricingWithoutPrintStillScalesPaperAndFilm(String length, int sheets, boolean laminate, String factor) {
        var order = single(sheets, "324", length, rates(STANDARD, laminate), Pricing.Chroma.NO_PRINTING, Map.of(CUTTING, 1));
        var quote = price(order, singlePlan(order), PRODUCTION, AUTO);
        var breakdown = quote.breakdown();
        var scaled = d(factor).multiply(BigDecimal.valueOf(sheets));
        dec(factor, breakdown.longSheetMultiplier());
        assertEquals(BigDecimal.ZERO, breakdown.printingRubles());
        assertTrue(breakdown.printingTiers().isEmpty());
        dec(scaled.multiply(d("10")).toPlainString(), breakdown.paperRubles());
        dec(laminate ? scaled.multiply(d("6")).toPlainString() : "0", breakdown.laminationRubles());
        dec(Integer.toString(sheets), breakdown.finishingRubles().get(CUTTING));
    }

    @Test
    void fixedRuleAndCustomProfileAreValidatedWithoutChangingSheetCount() {
        var order = single(51, "488", "487", rates(STANDARD, false), Pricing.Chroma.COLOR_ONE_SIDE, Map.of());
        var plan = singlePlan(order);
        var manual = new PricingEngine.Settings(PricingEngine.Mode.PRO, DEFAULT, Optional.of(d("2.25")));
        dec("2.25", price(order, plan, PRODUCTION, manual).breakdown().longSheetMultiplier());
        var regular = single(51, "487", "487", rates(STANDARD, false), Pricing.Chroma.COLOR_ONE_SIDE, Map.of());
        dec("1", price(regular, singlePlan(regular), PRODUCTION, manual).breakdown().longSheetMultiplier());
        var custom = new PricingEngine.LongSheetProfile(d("480"), 51, d("3"), d("2.25"));
        dec("3", price(regular, singlePlan(regular), PRODUCTION,
                new PricingEngine.Settings(PricingEngine.Mode.STANDARD, custom, Optional.empty())).breakdown().longSheetMultiplier());
        for (var invalid : List.of(
                new PricingEngine.Settings(PricingEngine.Mode.PRO, DEFAULT, Optional.of(d("0.99"))),
                new PricingEngine.Settings(PricingEngine.Mode.STANDARD, DEFAULT, Optional.of(d("2"))))) {
            assertRejected(ENGINE.calculate(order, plan, PRODUCTION, invalid), INVALID_INPUT, INVALID_VALUE);
        }
        assertEquals(51, plan.requiredSheets());
    }

    @Test
    void usesIndependentLongSheetCoefficientsAndCanPriceProductionLower() {
        var order = cards(1440, "488", rates(STANDARD, true), Map.of(CUTTING, 1));
        var result = planCards(order);
        var commercial = planned(result.commercial().orElseThrow());
        var production = planned(result.production());
        assertEquals(48, commercial.requiredSheets());
        assertEquals(54, production.requiredSheets());
        var commercialPrice = price(order, commercial, COMMERCIAL, AUTO);
        var productionPrice = price(order, production, PRODUCTION, AUTO);
        dec("2", commercialPrice.breakdown().longSheetMultiplier());
        dec("1.5", productionPrice.breakdown().longSheetMultiplier());
        assertTrue(commercialPrice.price().totals().rawTotalRubles()
                .compareTo(productionPrice.price().totals().rawTotalRubles()) > 0);
        var fixed = new PricingEngine.Settings(PricingEngine.Mode.PRO, DEFAULT, Optional.of(d("2")));
        var fixedCommercial = price(order, commercial, COMMERCIAL, fixed);
        var fixedProduction = price(order, production, PRODUCTION, fixed);
        dec("2", fixedCommercial.breakdown().longSheetMultiplier());
        dec("2", fixedProduction.breakdown().longSheetMultiplier());
        var fixedVariant = new OrderCalculator.Planned(commercial, fixedCommercial.price());
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Result(order,
                new OrderCalculator.Planned(production, productionPrice.price()), Optional.of(fixedVariant)));
        assertTrue(new OrderCalculator.Result(order, new OrderCalculator.Planned(production, fixedProduction.price()),
                Optional.of(fixedVariant)).selectedTotals().isPresent());
    }

    @ParameterizedTest
    @EnumSource(Pricing.Operation.class)
    void finishesOnlyActualProducts(Pricing.Operation operation) {
        int count = switch (operation) {
            case CUTTING, ROUND_CORNERS, BADGE_HOLE -> 1;
            default -> 3;
        };
        var order = cards(59, "488", rates(AGENCY, true), Map.of(operation, count));
        var result = planCards(order);
        for (var basis : Pricing.PriceBasis.values()) {
            var plan = planned(basis == PRODUCTION ? result.production() : result.commercial().orElseThrow());
            var quote = price(order, plan, basis, AUTO);
            assertEquals(Map.of(operation, BigDecimal.valueOf(59L * count)), quote.breakdown().finishingRubles());
            assertTrue(plan.layout().capacity() * plan.requiredSheets() > order.quantity());
        }
    }

    @Test
    void combinesOperationsAndRejectsInvalidCounts() {
        var order = single(3, "324", "487", rates(STANDARD, false), Pricing.Chroma.COLOR_ONE_SIDE,
                Map.of(CUTTING, 1, CREASING, 2, FOLDING, 0));
        var finish = price(order, singlePlan(order), PRODUCTION, AUTO).breakdown().finishingRubles();
        assertEquals(Map.of(CUTTING, d("3"), CREASING, d("6")), finish);
        for (var invalid : List.of(Map.of(CUTTING, 2), Map.of(FOLDING, -1))) {
            var request = single(3, "324", "487", rates(STANDARD, false), Pricing.Chroma.COLOR_ONE_SIDE, invalid);
            assertRejected(ENGINE.calculate(request, singlePlan(request), PRODUCTION, AUTO), INVALID_INPUT, INVALID_VALUE);
        }
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void rejectsFractionalValuesEvenWhenAnUntypedCallerBypassesTheIntegerMap() {
        Map counts = Map.of(CREASING, d("1.5"));
        assertThrows(IllegalArgumentException.class, () ->
                single(3, "324", "487", rates(STANDARD, false), Pricing.Chroma.COLOR_ONE_SIDE, counts));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void bothRequestContractsRejectUntypedKeysAndValues() {
        Map<Object, Object> nullKey = new HashMap<>();
        nullKey.put(null, 1);
        Map<Object, Object> nullValue = new HashMap<>();
        nullValue.put(CUTTING, null);
        var tariffs = rates(STANDARD, false);
        var layout = geometry("324", "487", "50", "90");
        for (Map malformed : List.of(Map.of("CUTTING", 1), Map.of("unknown", 1), Map.of(42, 1),
                nullKey, nullValue, Map.of(CUTTING, "1"), Map.of(CUTTING, d("1.5")))) {
            assertThrows(IllegalArgumentException.class, () ->
                    single(3, "324", "487", tariffs, Pricing.Chroma.COLOR_ONE_SIDE, malformed));
            assertThrows(IllegalArgumentException.class, () -> new Pricing.Request(layout, 3, PAPER,
                    Pricing.Chroma.COLOR_ONE_SIDE, new Pricing.NoLamination(), malformed, tariffs.rates(),
                    Optional.empty(), Optional.empty()));
        }
    }

    @Test
    void selectsDifferentTiersFor700CardsAndKeepsThePlanWhenOnlyOneTierIsUsable() {
        var regular = rates(STANDARD, true);
        var order = cards(700, "487", regular, Map.of());
        var result = planCards(order);
        var commercialPlan = planned(result.commercial().orElseThrow());
        var productionPlan = planned(result.production());
        assertEquals(24, commercialPlan.requiredSheets());
        assertEquals(26, productionPlan.requiredSheets());
        assertEquals(10, price(order, commercialPlan, COMMERCIAL, AUTO).breakdown().laminationTier().orElseThrow().minimumSheets());
        assertEquals(25, price(order, productionPlan, PRODUCTION, AUTO).breakdown().laminationTier().orElseThrow().minimumSheets());
        var broken = withLamination(regular, List.of(tier(25, "-1"), tier(10, "6")));
        var partial = cards(700, "487", broken, Map.of());
        var partialPlans = planCards(partial);
        var partialProductionPlan = planned(partialPlans.production());
        var partialCommercialPlan = planned(partialPlans.commercial().orElseThrow());
        var commercial = price(partial, partialCommercialPlan, COMMERCIAL, AUTO);
        var production = assertRejected(ENGINE.calculate(partial, partialProductionPlan, PRODUCTION, AUTO),
                DATA_UNAVAILABLE, INVALID_RATE);
        assertEquals("25", production.price().issues().get(0).parameters().get("tier"));
        var resultWithPrice = new OrderCalculator.Result(partial, new OrderCalculator.Planned(partialProductionPlan, production.price()),
                Optional.of(new OrderCalculator.Planned(partialCommercialPlan, commercial.price())));
        assertTrue(resultWithPrice.selectedTotals().isEmpty());
        assertSame(partialProductionPlan, assertInstanceOf(OrderCalculator.Planned.class, resultWithPrice.production()).plan());
        var chooseCommercial = new OrderCalculator.Result(choose(partial, COMMERCIAL), resultWithPrice.production(),
                resultWithPrice.commercial());
        assertEquals(Optional.of(commercial.price().totals()), chooseCommercial.selectedTotals());
    }

    @Test
    void verifiesExactSelectionsAndRejectsDuplicatesOfAnApplicableTier() {
        var regular = rates(STANDARD, true);
        var duplicate = withLamination(regular, List.of(tier(1, "6"), tier(1, "6.00")));
        var contradictory = withLamination(regular, List.of(tier(1, "6"), tier(1, "7")));
        var missing = withLamination(regular, List.of(tier(10, "6")));
        for (var duplicateRates : List.of(duplicate, contradictory)) {
            var order = cards(60, "487", duplicateRates, Map.of());
            assertRejected(ENGINE.calculate(order, planned(planCards(order).production()), PRODUCTION, AUTO),
                    DATA_UNAVAILABLE, AMBIGUOUS_RATE);
        }
        var missingOrder = cards(60, "487", missing, Map.of());
        assertRejected(ENGINE.calculate(missingOrder, planned(planCards(missingOrder).production()), PRODUCTION, AUTO),
                DATA_UNAVAILABLE, MISSING_RATE);

        for (var selection : List.of(
                new TariffContext.Selection(new Pricing.Paper("other:paper", 300), Optional.of(FILM_TARIFF)),
                new TariffContext.Selection(new Pricing.Paper(PAPER.tariffPositionKey(), 299), Optional.of(FILM_TARIFF)),
                new TariffContext.Selection(PAPER, Optional.of(new TariffContext.FilmSelection("Матовая рулонная", 124))),
                new TariffContext.Selection(PAPER, Optional.of(new TariffContext.FilmSelection("Глянцевая рулонная", 125))))) {
            var context = regular.rates();
            var tariffs = new OrderCalculator.AvailableTariffs(new TariffContext(STANDARD, context.paperPerSheet(),
                    context.printing(), context.lamination(), context.finishing(), Optional.of(selection)), Optional.of(FILM));
            var order = cards(60, "487", tariffs, Map.of());
            assertRejected(ENGINE.calculate(order, planned(planCards(order).production()), PRODUCTION, AUTO),
                    DATA_UNAVAILABLE, MISSING_RATE);
        }
    }

    @Test
    void keepsReadDiagnosticsAndIgnoresUnselectedTariffs() {
        var order = single(1, "324", "487", rates(STANDARD, false), Pricing.Chroma.COLOR_ONE_SIDE, Map.of(CREASING, 0));
        var inputs = order.tariffs();
        var context = ((OrderCalculator.AvailableTariffs) inputs).rates();
        var sparse = new OrderCalculator.AvailableTariffs(new TariffContext(STANDARD, rate("paper", "0"),
                Map.of(COLOR, List.of(tier(1, "0")), MONOCHROME, List.of(tier(1, "-10"))),
                List.of(), Map.of(CREASING, rate("unselected", "-99")), context.selection()), Optional.empty());
        var zero = single(1, "324", "487", sparse, Pricing.Chroma.COLOR_ONE_SIDE, Map.of(CREASING, 0));
        var zeroPlan = singlePlan(zero);
        var calculatedZero = price(zero, zeroPlan, PRODUCTION, AUTO).price();
        var selected = new OrderCalculator.Result(zero, new OrderCalculator.Planned(zeroPlan, calculatedZero), Optional.empty());
        dec("0", selected.selectedTotals().orElseThrow().totalRubles());
        for (var code : List.of(RATE_SOURCE_NOT_LOADED, RATE_READ_FAILED)) {
            var unavailable = request(order.layout(), 1, new OrderCalculator.UnavailableTariffs(List.of(problem(code))),
                    order.chroma(), Map.of(), order.lamination());
            assertRejected(ENGINE.calculate(unavailable, singlePlan(unavailable), PRODUCTION, AUTO), DATA_UNAVAILABLE, code);
        }
    }

    @Test
    void roundsOnlyAfterAddingExactComponentsAndIsIndependentOfTierOrder() {
        var regular = rates(STANDARD, false).rates();
        var color = new ArrayList<>(List.of(tier(1, "0.1249"), tier(5, "12")));
        Map<TariffContext.PrintSide, List<TariffContext.Tier>> print = Map.of(COLOR, color);
        var tariffs = new OrderCalculator.AvailableTariffs(new TariffContext(STANDARD, rate("paper", "0.1251"),
                print, List.of(), Map.of(), regular.selection()), Optional.empty());
        Collections.reverse(color);
        var reversed = new OrderCalculator.AvailableTariffs(new TariffContext(STANDARD, rate("paper", "0.1251"),
                print, List.of(), Map.of(), regular.selection()), Optional.empty());
        for (var snapshot : List.of(tariffs, reversed)) {
            var order = single(3, "324", "487", snapshot, Pricing.Chroma.COLOR_ONE_SIDE, Map.of());
            var quote = price(order, singlePlan(order), PRODUCTION, AUTO);
            dec("0.3753", quote.breakdown().paperRubles());
            dec("0.3747", quote.breakdown().printingRubles());
            dec("0.75", quote.price().totals().rawTotalRubles());
            dec("0.90", quote.price().totals().totalRubles());
        }
    }

    private static OrderCalculator.AvailableTariffs rates(TariffContext.Type type, boolean laminate) {
        var film = laminate ? Optional.of(FILM) : Optional.<OrderCalculator.Film>empty();
        var selection = new TariffContext.Selection(PAPER, film.map(ignored -> FILM_TARIFF));
        var printSteps = type == AGENCY ? new int[]{1000} : PRINT;
        var finishing = new EnumMap<Pricing.Operation, TariffContext.Rate>(Pricing.Operation.class);
        for (var operation : Pricing.Operation.values()) {
            finishing.put(operation, rate(operation.name(), "1"));
        }
        return new OrderCalculator.AvailableTariffs(new TariffContext(type, rate("paper", "10"),
                Map.of(COLOR, tiers(printSteps, "4"), MONOCHROME, tiers(printSteps, "3")),
                laminate ? tiers(LAMINATION, "6") : List.of(), finishing, Optional.of(selection)), film);
    }

    private static OrderCalculator.AvailableTariffs withLamination(OrderCalculator.AvailableTariffs original,
                                                                  List<TariffContext.Tier> lamination) {
        var rates = original.rates();
        return new OrderCalculator.AvailableTariffs(new TariffContext(rates.type(), rates.paperPerSheet(), rates.printing(),
                lamination, rates.finishing(), rates.selection()), original.film());
    }

    private static OrderCalculator.Request cards(int quantity, String height, OrderCalculator.AvailableTariffs tariffs,
                                                 Map<Pricing.Operation, Integer> operations) {
        return request(geometry("324", height, "50", "90"), quantity, tariffs, Pricing.Chroma.COLOR_ONE_SIDE, operations, ROLL);
    }

    private static OrderCalculator.Request single(int sheets, String w, String h, OrderCalculator.AvailableTariffs tariffs,
                                                  Pricing.Chroma chroma, Map<Pricing.Operation, Integer> operations) {
        var layout = geometry(w, h, "200", "200", "100");
        return request(layout, sheets, tariffs, chroma, operations,
                tariffs.film().isPresent() ? ROLL : new OrderCalculator.NoLamination());
    }

    private static OrderCalculator.Request request(LayoutInput layout, int quantity, OrderCalculator.TariffSnapshot tariffs,
                                                   Pricing.Chroma chroma, Map<Pricing.Operation, Integer> operations,
                                                   OrderCalculator.Lamination lamination) {
        return new OrderCalculator.Request(layout, quantity, PAPER.tariffPositionKey(),
                Optional.of(new FinishedOrderMass.PaperDensity(d("300.00"), LaminateSpecification.DensityStatus.CONFIRMED)),
                chroma, lamination, operations, tariffs, Optional.empty(), PRODUCTION);
    }

    private static LayoutInput geometry(String w, String h, String pw, String ph) {
        return geometry(w, h, pw, ph, "2.5");
    }

    private static LayoutInput geometry(String w, String h, String pw, String ph, String interval) {
        var zero = BigDecimal.ZERO;
        var edge = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        return new LayoutInput(new LayoutInput.SheetSize(d(w), d(h)), new LayoutInput.ProductSize(d(pw), d(ph)),
                new LayoutInput.Settings(edge, edge, edge, d(interval), Set.of(AS_GIVEN), Set.of(AS_GIVEN, ROTATED_90)));
    }

    private static OrderCalculator.Plan singlePlan(OrderCalculator.Request order) {
        var plan = planned(planCards(order).production());
        assertEquals(order.quantity(), plan.requiredSheets());
        return plan;
    }

    private static ProductionPlanner.Result planCards(OrderCalculator.Request order) {
        return new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0).plan(order, technology(List.of(AS_GIVEN)));
    }

    private static ProductionPlanner.Technology technology(List<LayoutInput.Orientation> feeds) {
        var material = new LaminateSpecification(roll(), Optional.empty(), Optional.empty(), "test-film",
                d("100"), MATTE, Optional.empty());
        return new ProductionPlanner.Technology(Optional.of(feeds),
                Optional.of(List.of(new ProductionPlanner.AvailableRoll(material, 0))));
    }

    private static OrderCalculator.Request auditOrder() {
        var selection = new TariffContext.Selection(PAPER, Optional.of(FILM_TARIFF));
        var printing = IntStream.of(PRINT).mapToObj(step -> tier(step, Integer.toString(step))).toList();
        var lamination = IntStream.of(LAMINATION).mapToObj(step -> tier(step, Integer.toString(step))).toList();
        var snapshot = new OrderCalculator.AvailableTariffs(new TariffContext(STANDARD, rate("paper", "10"),
                Map.of(COLOR, printing), lamination, Map.of(CUTTING, rate("cut", "1")), Optional.of(selection)),
                Optional.of(FILM));
        return choose(request(geometry("324", "487", "50", "90"), 60, snapshot, Pricing.Chroma.COLOR_BOTH_SIDES,
                Map.of(CUTTING, 1), ROLL), COMMERCIAL);
    }

    private static OrderCalculator.Request choose(OrderCalculator.Request order, Pricing.PriceBasis basis) {
        return new OrderCalculator.Request(order.layout(), order.quantity(), order.paperTariffPositionKey(),
                order.paperDensity(), order.chroma(), order.lamination(), order.operationsPerProduct(), order.tariffs(),
                order.longSheetRule(), basis);
    }

    private static OrderCalculator.Planned quotedVariant(OrderCalculator.Request order, OrderCalculator.Plan plan,
                                                         Pricing.PriceBasis basis) {
        return new OrderCalculator.Planned(plan, price(order, plan, basis, AUTO).price());
    }

    private static RollLaminationEngine.Roll roll() {
        return new RollLaminationEngine.Roll("test-roll", d("305"), 125);
    }

    private static OrderCalculator.Plan planned(ProductionPlanner.Outcome outcome) {
        return assertInstanceOf(ProductionPlanner.Planned.class, outcome).plan();
    }

    private static PricingEngine.Calculated price(OrderCalculator.Request order, OrderCalculator.Plan plan,
                                                   Pricing.PriceBasis basis, PricingEngine.Settings settings) {
        return assertInstanceOf(PricingEngine.Calculated.class, ENGINE.calculate(order, plan, basis, settings));
    }

    private static PricingEngine.Rejected assertRejected(PricingEngine.Result result, PricingEngine.Failure kind,
                                                         CalculationIssue.Code code) {
        var rejected = assertInstanceOf(PricingEngine.Rejected.class, result);
        assertEquals(kind, rejected.kind());
        assertEquals(List.of(code), rejected.price().issues().stream().map(CalculationIssue::code).toList());
        return rejected;
    }

    private static void amounts(PricingEngine.Calculated quote, String paper, String print, String lamination,
                                String cut, String raw, String unit, String total) {
        var breakdown = quote.breakdown();
        dec(paper, breakdown.paperRubles());
        dec(print, breakdown.printingRubles());
        dec(lamination, breakdown.laminationRubles());
        dec(cut, breakdown.finishingRubles().get(CUTTING));
        dec(raw, quote.price().totals().rawTotalRubles());
        dec(unit, quote.price().totals().pricePerProductRubles());
        dec(total, quote.price().totals().totalRubles());
    }

    private static int expectedPrint(int sheets) {
        return IntStream.of(PRINT).filter(step -> step <= sheets).max().orElseThrow();
    }

    private static List<TariffContext.Tier> tiers(int[] steps, String amount) {
        return IntStream.of(steps).mapToObj(step -> tier(step, amount)).toList();
    }

    private static TariffContext.Tier tier(int step, String amount) {
        return new TariffContext.Tier(step, rate("test:" + step, amount));
    }

    private static TariffContext.Rate rate(String key, String amount) {
        return new TariffContext.Rate(key, d(amount));
    }

    private static CalculationIssue problem(CalculationIssue.Code code) {
        return new CalculationIssue(code, Optional.empty(), Map.of());
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static void dec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), () -> expected + " != " + actual.toPlainString());
    }
}
