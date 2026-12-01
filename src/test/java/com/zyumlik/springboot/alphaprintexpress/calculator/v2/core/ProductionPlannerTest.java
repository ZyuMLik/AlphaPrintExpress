package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.AMBIGUOUS_ROLL_PRIORITY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.COMMERCIAL_ASSUMPTION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.CONFLICTING_ROLL_MATERIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.DOES_NOT_FIT;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.FEED_ORIENTATION_UNSUPPORTED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.INVALID_VALUE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_RATE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_SETTING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.NO_COMPATIBLE_ROLL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.ROLL_CATALOG_UNAVAILABLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.GLOSSY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.FailureKind.DATA_UNAVAILABLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.FailureKind.INFEASIBLE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.FailureKind.INVALID_INPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionPlannerTest {
    private static final ProductionPlanner PLANNER = new ProductionPlanner(CompatibilityProfile.CALCULATOR_1_0);
    private static final LayoutInput CARDS = geometry("324", "487", "50", "90");
    private static final int RUN = 60;
    private static final List<LayoutInput.Orientation> LONG_FEED = List.of(AS_GIVEN);
    private static final CalculationIssue MISSING_PRICE = new CalculationIssue(MISSING_RATE, Optional.empty(), Map.of());

    @ParameterizedTest
    @CsvSource({"32,GLOSSY,330,1", "75,MATTE,330,1", "125,GLOSSY,305,2", "250,MATTE,305,2"})
    void buildsStandardVariantsUsingOnlyConfirmedProductionWidth(int thickness,
            LaminateSpecification.Surface surface, String width, int variants) {
        var film = new OrderCalculator.Film(surface, thickness);
        var material = stock(film, width, "physical", 1);
        var result = PLANNER.plan(order(CARDS, selection(film)), technology(LONG_FEED, material));
        var production = planned(result.production());

        assertSame(material.material(), production.productionMaterial().orElseThrow());
        assertDecimal(width, verifiedLamination(production).roll().widthMm());
        assertEquals(thickness, verifiedLamination(production).roll().thicknessMicrons());
        assertEquals(variants == 2, result.commercial().isPresent());
        assertEquals(variants == 2, result.rollWidthWarning().isPresent());
        if (variants == 2) {
            var commercial = planned(result.commercial().orElseThrow());
            assertTrue(commercial.productionMaterial().isEmpty());
            assertDecimal("330", verifiedLamination(commercial).roll().widthMm());
        }
    }

    @ParameterizedTest
    @CsvSource({"305,false", "330,true"})
    void proUsesItsExplicitWidthWithoutConfusingTheConditionalRollWithStock(String width, boolean dual) {
        var film = new OrderCalculator.Film(MATTE, 125);
        var material = stock(film, "305", "physical", 1);
        var selected = new OrderCalculator.RollLamination(film, Optional.of(decimal(width)), Optional.of(material.material()));
        var result = PLANNER.plan(order(CARDS, selected), technology(LONG_FEED, material));

        assertDecimal("305", verifiedLamination(planned(result.production())).roll().widthMm());
        assertEquals(dual, result.commercial().isPresent());
        assertEquals(dual, result.rollWidthWarning().isPresent());
    }

    @Test
    void proCanUseAnActual330MmRollAsItsOnlyPlan() {
        var film = new OrderCalculator.Film(MATTE, 75);
        var material = stock(film, "330", "wide-stock", 0);
        var selected = new OrderCalculator.RollLamination(film, Optional.of(decimal("330")), Optional.of(material.material()));
        var result = PLANNER.plan(order(CARDS, selected), technology(LONG_FEED, material));

        assertGrid(planned(result.production()).plan(), AS_GIVEN, 6, 5, 2);
        assertTrue(result.commercial().isEmpty());
        assertTrue(result.rollWidthWarning().isEmpty());
    }

    @Test
    void plansTheControlOrderAndExposesPlansCompatibleWithTheOrderContract() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var request = order(CARDS, selection(film));
        var result = PLANNER.plan(request, technology(LONG_FEED, stock(film, "305", "physical", 1)));
        var production = planned(result.production());
        var commercial = planned(result.commercial().orElseThrow());

        assertGrid(production.plan(), ROTATED_90, 3, 9, 3);
        assertGrid(commercial.plan(), AS_GIVEN, 6, 5, 2);
        assertSame(CARDS.sheet(), production.plan().layout().sheet());
        assertSame(CARDS.sheet(), commercial.plan().layout().sheet());
        assertDecimal("891210", verifiedLamination(production).filmConsumedBothSidesMm2());
        assertDecimal("642840", verifiedLamination(commercial).filmConsumedBothSidesMm2());
        assertDecimal("9.5", verifiedLamination(production).band().startMm());
        assertDecimal("314.5", verifiedLamination(production).band().endMm());
        assertEquals(Map.of("assumedWidthMm", "330", "actualWidthMm", "305"), result.rollWidthWarning().orElseThrow().parameters());

        var unavailable = new OrderCalculator.Unpriced(List.of(MISSING_PRICE));
        var orderResult = new OrderCalculator.Result(request, new OrderCalculator.Planned(production.plan(), unavailable),
                Optional.of(new OrderCalculator.Planned(commercial.plan(), unavailable)));
        assertEquals(result.rollWidthWarning(), orderResult.rollWidthWarning());
    }

    @Test
    void nonLaminatedOrdersUseOrdinaryCuttingWithoutLaminationSettings() {
        var result = PLANNER.plan(order(CARDS, new OrderCalculator.NoLamination()),
                new ProductionPlanner.Technology(Optional.empty(), Optional.empty()));
        var production = planned(result.production());

        assertGrid(production.plan(), AS_GIVEN, 6, 5, 2);
        assertTrue(production.plan().lamination().isEmpty());
        assertTrue(production.productionMaterial().isEmpty());
        assertTrue(result.commercial().isEmpty());
    }

    @Test
    void reducesTheSquareGridAndRejectsAnUnconstrainedPartiallyCoveredGrid() {
        var square = geometry("324", "487", "50", "50");
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var result = PLANNER.plan(order(square, selection(film)), technology(LONG_FEED, stock(film, "305", "physical", 0)));
        var production = planned(result.production());
        var commercial = planned(result.commercial().orElseThrow());

        assertGrid(production.plan(), AS_GIVEN, 5, 9, 2);
        assertGrid(commercial.plan(), AS_GIVEN, 6, 9, 2);
        verifiedLamination(production);
        assertEquals(COMMERCIAL_ASSUMPTION, result.rollWidthWarning().orElseThrow().code());

        var pass = verifiedLamination(production);
        var review = new RollLaminationEngine().calculate(new RollLaminationEngine.Request(square.sheet(), AS_GIVEN,
                pass.roll(), 2, OptionalInt.of(RUN), Optional.of(commercial.plan().layout())));
        assertInstanceOf(RollLaminationEngine.CoverageReviewRequired.class, review);
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.Plan(commercial.plan().layout(), RUN, 2,
                Optional.of(new OrderCalculator.RollPass(pass.roll(), film.surface(), AS_GIVEN))));
    }

    @Test
    void keepsTheCommercialGridWhenAProductionGridCannotFit() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var result = PLANNER.plan(order(geometry("324", "487", "310", "450"), selection(film)),
                technology(LONG_FEED, stock(film, "305", "physical", 0)));

        assertFailure(result.production(), INFEASIBLE, DOES_NOT_FIT);
        assertGrid(planned(result.commercial().orElseThrow()).plan(), AS_GIVEN, 1, 1, RUN);
    }

    @Test
    void differentiatesMissingSettingsUnknownCatalogAndConfirmedEmptyCatalog() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var order = order(CARDS, selection(film));
        var missingTech = PLANNER.plan(order, new ProductionPlanner.Technology(Optional.empty(), Optional.empty()));
        assertFailure(missingTech.production(), DATA_UNAVAILABLE, MISSING_SETTING, ROLL_CATALOG_UNAVAILABLE);
        assertFailure(missingTech.commercial().orElseThrow(), DATA_UNAVAILABLE, MISSING_SETTING);

        var unknownCatalog = PLANNER.plan(order, new ProductionPlanner.Technology(Optional.of(LONG_FEED), Optional.empty()));
        assertFailure(unknownCatalog.production(), DATA_UNAVAILABLE, ROLL_CATALOG_UNAVAILABLE);
        assertGrid(planned(unknownCatalog.commercial().orElseThrow()).plan(), AS_GIVEN, 6, 5, 2);

        var emptyCatalog = PLANNER.plan(order, technology(LONG_FEED));
        assertFailure(emptyCatalog.production(), INFEASIBLE, NO_COMPATIBLE_ROLL);
        assertGrid(planned(emptyCatalog.commercial().orElseThrow()).plan(), AS_GIVEN, 6, 5, 2);
    }

    @Test
    void rejectsUnlistedFeedAndUsesAnotherPermittedFeedAfterAFailedCandidate() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var input = order(geometry("324", "487", "300", "400"), selection(film));
        var material = stock(film, "305", "physical", 0);
        assertFailure(PLANNER.plan(input, technology(List.of(), material)).production(), INFEASIBLE,
                FEED_ORIENTATION_UNSUPPORTED);
        assertFailure(PLANNER.plan(input, technology(List.of(ROTATED_90), material)).production(), INFEASIBLE, DOES_NOT_FIT);

        var production = planned(PLANNER.plan(input, technology(List.of(ROTATED_90, AS_GIVEN), material)).production());
        assertEquals(AS_GIVEN, verifiedLamination(production).feedOrientation());
    }

    @Test
    void maximizesCapacityAcrossThePermittedDirectionsBeforeUsingTheProfilePriority() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var result = PLANNER.plan(order(CARDS, selection(film)),
                technology(List.of(ROTATED_90, AS_GIVEN), stock(film, "305", "physical", 0)));
        var production = planned(result.production());
        assertGrid(production.plan(), ROTATED_90, 3, 9, 3);
        assertEquals(AS_GIVEN, verifiedLamination(production).feedOrientation());
    }

    @Test
    void equalCapacityKeepsOriginalOrientationAndUsesTheConfiguredFeedPriority() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var square = geometry("324", "324", "50", "50");
        var material = stock(film, "305", "physical", 0);
        var result = PLANNER.plan(order(square, selection(film)), technology(List.of(ROTATED_90, AS_GIVEN), material));
        var production = planned(result.production());

        assertGrid(production.plan(), AS_GIVEN, 6, 5, 2);
        assertEquals(AS_GIVEN, production.plan().layout().feedOrientation());
        assertEquals(ROTATED_90, verifiedLamination(production).feedOrientation());
        assertSame(square.sheet(), production.plan().layout().sheet());
    }

    @Test
    void originalProductOrientationWinsAnEqualCapacityAcrossDifferentFeeds() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var request = order(geometry("318", "318", "75", "76"), selection(film));
        var material = stock(film, "305", "physical", 0);
        var preferredFeedOnly = planned(PLANNER.plan(request, technology(LONG_FEED, material)).production());
        var both = planned(PLANNER.plan(request, technology(List.of(AS_GIVEN, ROTATED_90), material)).production());

        assertGrid(preferredFeedOnly.plan(), ROTATED_90, 3, 4, 5);
        assertGrid(both.plan(), AS_GIVEN, 4, 3, 5);
        assertEquals(ROTATED_90, verifiedLamination(both).feedOrientation());
    }

    @Test
    void filtersIncompatibleStockAndResolvesStockPriorityWithoutCatalogOrder() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var chosen = stock(film, "305", "chosen", 1);
        var second = stock(film, "305", "second", 2);
        var wrongWidth = stock(film, "330", "incompatible-width", 0);
        var wrongThickness = stock(new OrderCalculator.Film(GLOSSY, 250), "305", "incompatible-thickness", 0);
        var wrongSurface = stock(new OrderCalculator.Film(MATTE, 125), "305", "incompatible-surface", 0);
        var request = order(CARDS, selection(film));
        var first = PLANNER.plan(request, technology(LONG_FEED, second, wrongSurface, chosen, wrongWidth, wrongThickness));
        var reverse = PLANNER.plan(request, technology(LONG_FEED, wrongThickness, wrongWidth, chosen, wrongSurface, second));

        assertSame(chosen.material(), planned(first.production()).productionMaterial().orElseThrow());
        assertSame(chosen.material(), planned(reverse.production()).productionMaterial().orElseThrow());
        assertFailure(PLANNER.plan(request, technology(LONG_FEED, wrongWidth, wrongThickness, wrongSurface)).production(),
                INFEASIBLE, NO_COMPATIBLE_ROLL);
    }

    @Test
    void requiresAnExplicitPriorityForIndistinguishableStockAndHonorsAPinnedMaterial() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var first = stock(film, "305", "first", 0);
        var second = stock(film, "305", "second", 0);
        var technology = technology(LONG_FEED, first, second);
        assertFailure(PLANNER.plan(order(CARDS, selection(film)), technology).production(),
                DATA_UNAVAILABLE, AMBIGUOUS_ROLL_PRIORITY);

        var selection = new OrderCalculator.RollLamination(film, Optional.of(decimal("305")), Optional.of(second.material()));
        var result = PLANNER.plan(order(CARDS, selection), technology);
        assertSame(second.material(), planned(result.production()).productionMaterial().orElseThrow());
        assertFailure(PLANNER.plan(order(CARDS, selection), technology(LONG_FEED, first)).production(),
                INFEASIBLE, NO_COMPATIBLE_ROLL);
    }

    @ParameterizedTest
    @CsvSource({"125,MATTE", "125,GLOSSY", "250,MATTE", "250,GLOSSY"})
    void ordinaryFilmCannotOverrideItsWidthInStandardOrPro(int thickness, LaminateSpecification.Surface surface) {
        var film = new OrderCalculator.Film(surface, thickness);
        var override = new OrderCalculator.RollWidths(decimal("330"), decimal("330"));
        for (var requestedWidth : List.of(Optional.<BigDecimal>empty(), Optional.of(decimal("330")), Optional.of(decimal("305")))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new OrderCalculator.RollLamination(film, requestedWidth, Optional.empty(), override));
        }
        var actualRoll = stock(film, "305", "physical", 0);
        var explicit = new OrderCalculator.RollLamination(film, Optional.of(decimal("305")), Optional.empty());
        var result = PLANNER.plan(order(CARDS, explicit), technology(LONG_FEED, actualRoll));
        assertDecimal("305", verifiedLamination(planned(result.production())).roll().widthMm());
        assertTrue(result.commercial().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"28,silk-feel", "42,silk-feel-ultra-bond", "28,holographic", "125,future-special"})
    void usesOnlyExternallyApprovedWidthsForAnExplicitSpecialMaterial(int thickness, String materialKey) {
        var film = new OrderCalculator.Film(MATTE, thickness, Optional.of(materialKey));
        assertThrows(IllegalArgumentException.class, () -> selection(film));
        var widths = new OrderCalculator.RollWidths(decimal("340"), decimal("310"));
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(), widths);
        var request = order(CARDS, selection);
        var catalog = List.of(stock(film, "310", materialKey, 1), stock(film, "310", "another-material", 0));
        var unknown = PLANNER.plan(request, new ProductionPlanner.Technology(Optional.of(LONG_FEED), Optional.of(catalog)));
        assertFailure(unknown.production(), DATA_UNAVAILABLE, MISSING_SETTING);
        assertFailure(unknown.commercial().orElseThrow(), DATA_UNAVAILABLE, MISSING_SETTING);
        var approved = new ProductionPlanner.Technology(Optional.of(LONG_FEED), Optional.of(catalog), Map.of(film, widths));

        var wrongWidths = new OrderCalculator.RollWidths(decimal("340"), decimal("330"));
        var forged = order(CARDS, new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(), wrongWidths));
        assertFailure(PLANNER.plan(forged, approved).production(), INVALID_INPUT, INVALID_VALUE);
        assertFailure(PLANNER.plan(forged, approved).commercial().orElseThrow(), INVALID_INPUT, INVALID_VALUE);

        var result = PLANNER.plan(request, approved);
        var actual = verifiedLamination(planned(result.production())).roll();
        assertEquals(materialKey, actual.materialKey());
        assertDecimal("310", actual.widthMm());
        assertDecimal("340", verifiedLamination(planned(result.commercial().orElseThrow())).roll().widthMm());
    }

    @Test
    void mergesScaleEquivalentCatalogRowsWithoutDependingOnTheirOrder() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var first = stock(film, "305", "same", 0, "100.00", density("35.5", CONFIRMED));
        var second = stock(film, "305.0", "same", 0, "100", density("35.500", CONFIRMED));
        var request = order(CARDS, selection(film));
        var forward = planned(PLANNER.plan(request, technology(LONG_FEED, first, second)).production());
        var reverse = planned(PLANNER.plan(request, technology(LONG_FEED, second, first)).production());

        assertEquals(forward.productionMaterial(), reverse.productionMaterial());
        assertEquals(forward.plan().lamination(), reverse.plan().lamination());
        assertGrid(forward.plan(), ROTATED_90, 3, 9, 3);
        assertEquals(List.of(CalculationIssue.Code.COMPATIBILITY_LAYOUT),
                forward.warnings().stream().map(CalculationIssue::code).toList());
    }

    @ParameterizedTest
    @CsvSource({"305,330,100,35.5,0", "305,305,101,35.5,0", "305,305,100,70,0", "305,305,100,35.5,1",
            "325,330,100,35.5,0"})
    void conflictingRowsWithTheSameKeyAreReportedEvenIfTheirWidthIsIncompatible(String firstWidth, String secondWidth,
            String length, String grams, int priority) {
        var film = new OrderCalculator.Film(MATTE, 125);
        var first = stock(film, firstWidth, "same", 0, "100", density("35.5", CONFIRMED));
        var second = stock(film, secondWidth, "same", priority, length, density(grams, CONFIRMED));
        var request = order(CARDS, selection(film));
        var forward = PLANNER.plan(request, technology(LONG_FEED, first, second));
        var reverse = PLANNER.plan(request, technology(LONG_FEED, second, first));

        assertFailure(forward.production(), DATA_UNAVAILABLE, CONFLICTING_ROLL_MATERIAL);
        assertEquals(forward.production(), reverse.production());
        var diagnostic = assertInstanceOf(ProductionPlanner.Failed.class, forward.production()).issues().get(0);
        assertEquals(Map.of("materialKey", "same"), diagnostic.parameters());
        assertGrid(planned(forward.commercial().orElseThrow()).plan(), AS_GIVEN, 6, 5, 2);

        var good = stock(film, "305", "usable", 8);
        var withAlternative = planned(PLANNER.plan(request, technology(LONG_FEED, first, good, second)).production());
        assertSame(good.material(), withAlternative.productionMaterial().orElseThrow());
        assertTrue(withAlternative.warnings().contains(diagnostic));
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void catalogConflictDoesNotOverrideProvenGeometricInfeasibility(boolean includeUsableRoll) {
        var film = new OrderCalculator.Film(MATTE, 125);
        var first = stock(film, "305", "conflict", 0, "100", density("35.5", CONFIRMED));
        var second = stock(film, "305", "conflict", 0, "100", density("70", CONFIRMED));
        var request = order(geometry("324", "487", "310", "450"), selection(film));
        var feeds = List.of(AS_GIVEN, ROTATED_90);
        var usable = stock(film, "305", "usable", 8);
        var forward = includeUsableRoll ? technology(feeds, first, usable, second) : technology(feeds, first, second);
        var reverse = includeUsableRoll ? technology(feeds, second, usable, first) : technology(feeds, second, first);
        var result = PLANNER.plan(request, forward);

        assertFailure(result.production(), INFEASIBLE, CONFLICTING_ROLL_MATERIAL, DOES_NOT_FIT);
        assertEquals(result.production(), PLANNER.plan(request, reverse).production());
        assertGrid(planned(result.commercial().orElseThrow()).plan(), AS_GIVEN, 1, 1, RUN);
        assertEquals(COMMERCIAL_ASSUMPTION, result.rollWidthWarning().orElseThrow().code());
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void catalogConflictDoesNotOverrideAConfirmedEmptyFeedProfile(boolean includeUsableRoll) {
        var film = new OrderCalculator.Film(MATTE, 125);
        var first = stock(film, "305", "conflict", 0, "100", density("35.5", CONFIRMED));
        var second = stock(film, "305", "conflict", 0, "100", density("70", CONFIRMED));
        var feeds = List.<LayoutInput.Orientation>of();
        var catalog = includeUsableRoll ? technology(feeds, first, stock(film, "305", "usable", 8), second)
                : technology(feeds, first, second);
        var result = PLANNER.plan(order(CARDS, selection(film)), catalog);

        assertFailure(result.production(), INFEASIBLE, CONFLICTING_ROLL_MATERIAL, FEED_ORIENTATION_UNSUPPORTED);
        assertFailure(result.commercial().orElseThrow(), INFEASIBLE, FEED_ORIENTATION_UNSUPPORTED);
    }

    @Test
    void keepsCatalogConflictUnresolvedWhenAtLeastOnePermittedFeedCouldWork() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var first = stock(film, "305", "conflict", 0, "100", density("35.5", CONFIRMED));
        var second = stock(film, "305", "conflict", 0, "100", density("70", CONFIRMED));
        var request = order(geometry("324", "487", "300", "400"), selection(film));
        var feeds = List.of(ROTATED_90, AS_GIVEN);
        var result = PLANNER.plan(request, technology(feeds, first, second));

        assertFailure(result.production(), DATA_UNAVAILABLE, CONFLICTING_ROLL_MATERIAL);
        var usable = stock(film, "305", "usable", 8);
        var production = planned(PLANNER.plan(request, technology(feeds, second, usable, first)).production());
        assertSame(usable.material(), production.productionMaterial().orElseThrow());
        assertEquals(AS_GIVEN, verifiedLamination(production).feedOrientation());
        assertTrue(production.warnings().stream().anyMatch(issue -> issue.code() == CONFLICTING_ROLL_MATERIAL));
    }

    @Test
    void unknownCatalogMattersOnlyWhenTheKnownGeometryCouldFit() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var selection = selection(film);
        var unknownCatalog = new ProductionPlanner.Technology(Optional.of(LONG_FEED), Optional.empty());
        var impossible = order(geometry("324", "487", "310", "450"), selection);

        assertFailure(PLANNER.plan(impossible, unknownCatalog).production(), INFEASIBLE, ROLL_CATALOG_UNAVAILABLE, DOES_NOT_FIT);
        assertFailure(PLANNER.plan(order(CARDS, selection), unknownCatalog).production(), DATA_UNAVAILABLE,
                ROLL_CATALOG_UNAVAILABLE);
    }

    @ParameterizedTest(name = "{0}, {1}, {2}")
    @CsvSource(delimiter = '|', textBlock = """
            UNKNOWN      | UNKNOWN  | UNDETERMINED | DATA_UNAVAILABLE | MISSING_SETTING ROLL_CATALOG_UNAVAILABLE
            EMPTY        | UNKNOWN  | UNDETERMINED | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL
            INCOMPATIBLE | UNKNOWN  | UNDETERMINED | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL
            COMPATIBLE   | UNKNOWN  | UNDETERMINED | DATA_UNAVAILABLE | MISSING_SETTING
            CONFLICT     | UNKNOWN  | UNDETERMINED | DATA_UNAVAILABLE | MISSING_SETTING CONFLICTING_ROLL_MATERIAL
            MIXED        | UNKNOWN  | UNDETERMINED | DATA_UNAVAILABLE | MISSING_SETTING CONFLICTING_ROLL_MATERIAL

            UNKNOWN      | UNKNOWN  | TOO_WIDE     | INFEASIBLE       | MISSING_SETTING ROLL_CATALOG_UNAVAILABLE DOES_NOT_FIT
            EMPTY        | UNKNOWN  | TOO_WIDE     | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL DOES_NOT_FIT
            INCOMPATIBLE | UNKNOWN  | TOO_WIDE     | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL DOES_NOT_FIT
            COMPATIBLE   | UNKNOWN  | TOO_WIDE     | INFEASIBLE       | MISSING_SETTING DOES_NOT_FIT
            CONFLICT     | UNKNOWN  | TOO_WIDE     | INFEASIBLE       | MISSING_SETTING CONFLICTING_ROLL_MATERIAL DOES_NOT_FIT
            MIXED        | UNKNOWN  | TOO_WIDE     | INFEASIBLE       | MISSING_SETTING CONFLICTING_ROLL_MATERIAL DOES_NOT_FIT

            UNKNOWN      | NONE     | UNDETERMINED | INFEASIBLE       | ROLL_CATALOG_UNAVAILABLE FEED_ORIENTATION_UNSUPPORTED
            EMPTY        | NONE     | UNDETERMINED | INFEASIBLE       | NO_COMPATIBLE_ROLL FEED_ORIENTATION_UNSUPPORTED
            INCOMPATIBLE | NONE     | UNDETERMINED | INFEASIBLE       | NO_COMPATIBLE_ROLL FEED_ORIENTATION_UNSUPPORTED
            COMPATIBLE   | NONE     | UNDETERMINED | INFEASIBLE       | FEED_ORIENTATION_UNSUPPORTED
            CONFLICT     | NONE     | UNDETERMINED | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL FEED_ORIENTATION_UNSUPPORTED
            MIXED        | NONE     | UNDETERMINED | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL FEED_ORIENTATION_UNSUPPORTED

            UNKNOWN      | NONE     | TOO_WIDE     | INFEASIBLE       | ROLL_CATALOG_UNAVAILABLE FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            EMPTY        | NONE     | TOO_WIDE     | INFEASIBLE       | NO_COMPATIBLE_ROLL FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            INCOMPATIBLE | NONE     | TOO_WIDE     | INFEASIBLE       | NO_COMPATIBLE_ROLL FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            COMPATIBLE   | NONE     | TOO_WIDE     | INFEASIBLE       | FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            CONFLICT     | NONE     | TOO_WIDE     | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            MIXED        | NONE     | TOO_WIDE     | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT

            UNKNOWN      | ONE      | FITS         | DATA_UNAVAILABLE | ROLL_CATALOG_UNAVAILABLE
            EMPTY        | ONE      | FITS         | INFEASIBLE       | NO_COMPATIBLE_ROLL
            INCOMPATIBLE | ONE      | FITS         | INFEASIBLE       | NO_COMPATIBLE_ROLL
            COMPATIBLE   | ONE      | FITS         | PLANNED          | COMPATIBILITY_LAYOUT
            CONFLICT     | ONE      | FITS         | DATA_UNAVAILABLE | CONFLICTING_ROLL_MATERIAL
            MIXED        | ONE      | FITS         | PLANNED          | CONFLICTING_ROLL_MATERIAL COMPATIBILITY_LAYOUT

            UNKNOWN      | ONE      | TOO_WIDE     | INFEASIBLE       | ROLL_CATALOG_UNAVAILABLE DOES_NOT_FIT
            EMPTY        | ONE      | TOO_WIDE     | INFEASIBLE       | NO_COMPATIBLE_ROLL DOES_NOT_FIT
            INCOMPATIBLE | ONE      | TOO_WIDE     | INFEASIBLE       | NO_COMPATIBLE_ROLL DOES_NOT_FIT
            COMPATIBLE   | ONE      | TOO_WIDE     | INFEASIBLE       | DOES_NOT_FIT
            CONFLICT     | ONE      | TOO_WIDE     | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL DOES_NOT_FIT
            MIXED        | ONE      | TOO_WIDE     | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL DOES_NOT_FIT

            UNKNOWN      | BOTH     | FITS         | DATA_UNAVAILABLE | ROLL_CATALOG_UNAVAILABLE
            EMPTY        | BOTH     | FITS         | INFEASIBLE       | NO_COMPATIBLE_ROLL
            INCOMPATIBLE | BOTH     | FITS         | INFEASIBLE       | NO_COMPATIBLE_ROLL
            COMPATIBLE   | BOTH     | FITS         | PLANNED          | COMPATIBILITY_LAYOUT
            CONFLICT     | BOTH     | FITS         | DATA_UNAVAILABLE | CONFLICTING_ROLL_MATERIAL
            MIXED        | BOTH     | FITS         | PLANNED          | CONFLICTING_ROLL_MATERIAL COMPATIBILITY_LAYOUT

            UNKNOWN      | BOTH     | TOO_WIDE     | INFEASIBLE       | ROLL_CATALOG_UNAVAILABLE DOES_NOT_FIT
            EMPTY        | BOTH     | TOO_WIDE     | INFEASIBLE       | NO_COMPATIBLE_ROLL DOES_NOT_FIT
            INCOMPATIBLE | BOTH     | TOO_WIDE     | INFEASIBLE       | NO_COMPATIBLE_ROLL DOES_NOT_FIT
            COMPATIBLE   | BOTH     | TOO_WIDE     | INFEASIBLE       | DOES_NOT_FIT
            CONFLICT     | BOTH     | TOO_WIDE     | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL DOES_NOT_FIT
            MIXED        | BOTH     | TOO_WIDE     | INFEASIBLE       | CONFLICTING_ROLL_MATERIAL DOES_NOT_FIT
            """)
    void combinesIndependentTechnologyDiagnostics(CatalogState catalog, FeedState feeds, GeometryState geometry,
                                                  String status, String codes) {
        var film = new OrderCalculator.Film(MATTE, 125);
        var layout = switch (geometry) {
            case FITS -> CARDS;
            case TOO_WIDE -> geometry("324", "487", "310", "450");
            case UNDETERMINED -> geometry("324", "487", "300", "400");
        };
        var request = order(layout, selection(film));
        var rows = catalog.rows(film, "conflict");
        var result = PLANNER.plan(request, new ProductionPlanner.Technology(feeds.directions(), rows));

        assertMatrixOutcome(result.production(), status, codes);
        var commercial = result.commercial().orElseThrow();
        switch (feeds) {
            case UNKNOWN -> assertFailure(commercial, DATA_UNAVAILABLE, MISSING_SETTING);
            case NONE -> assertFailure(commercial, INFEASIBLE, FEED_ORIENTATION_UNSUPPORTED);
            case ONE, BOTH -> {
                var plan = planned(commercial);
                assertGrid(plan.plan(), AS_GIVEN, geometry == GeometryState.FITS ? 6 : 1,
                        geometry == GeometryState.FITS ? 5 : 1, geometry == GeometryState.FITS ? 2 : RUN);
                assertDecimal("330", verifiedLamination(plan).roll().widthMm());
            }
        }
        if (catalog == CatalogState.CONFLICT || catalog == CatalogState.MIXED) {
            var reversed = rows.map(entries -> {
                var copy = new ArrayList<>(entries);
                Collections.reverse(copy);
                return List.copyOf(copy);
            });
            var reversedProduction = PLANNER.plan(request,
                    new ProductionPlanner.Technology(feeds.directions(), reversed)).production();
            assertMatrixOutcome(reversedProduction, status, codes);
            if (result.production() instanceof ProductionPlanner.Failed) {
                assertEquals(result.production(), reversedProduction);
            } else {
                var forwardPlan = planned(result.production());
                var reversedPlan = planned(reversedProduction);
                assertEquals(forwardPlan.warnings(), reversedPlan.warnings());
                assertEquals(forwardPlan.productionMaterial(), reversedPlan.productionMaterial());
                assertEquals(forwardPlan.plan().layout(), reversedPlan.plan().layout());
            }
        }
    }

    @ParameterizedTest(name = "{0}, {1}")
    @CsvSource(delimiter = '|', textBlock = """
            UNKNOWN      | UNKNOWN | DATA_UNAVAILABLE | MISSING_SETTING MISSING_SETTING ROLL_CATALOG_UNAVAILABLE
            EMPTY        | UNKNOWN | INFEASIBLE       | MISSING_SETTING MISSING_SETTING NO_COMPATIBLE_ROLL
            INCOMPATIBLE | UNKNOWN | DATA_UNAVAILABLE | MISSING_SETTING MISSING_SETTING
            COMPATIBLE   | UNKNOWN | DATA_UNAVAILABLE | MISSING_SETTING MISSING_SETTING
            CONFLICT     | UNKNOWN | DATA_UNAVAILABLE | MISSING_SETTING MISSING_SETTING CONFLICTING_ROLL_MATERIAL

            UNKNOWN      | NONE    | INFEASIBLE       | MISSING_SETTING ROLL_CATALOG_UNAVAILABLE FEED_ORIENTATION_UNSUPPORTED
            EMPTY        | NONE    | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL FEED_ORIENTATION_UNSUPPORTED
            INCOMPATIBLE | NONE    | INFEASIBLE       | MISSING_SETTING FEED_ORIENTATION_UNSUPPORTED
            COMPATIBLE   | NONE    | INFEASIBLE       | MISSING_SETTING FEED_ORIENTATION_UNSUPPORTED
            CONFLICT     | NONE    | INFEASIBLE       | MISSING_SETTING CONFLICTING_ROLL_MATERIAL FEED_ORIENTATION_UNSUPPORTED

            UNKNOWN      | ONE     | DATA_UNAVAILABLE | MISSING_SETTING ROLL_CATALOG_UNAVAILABLE
            EMPTY        | ONE     | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL
            INCOMPATIBLE | ONE     | DATA_UNAVAILABLE | MISSING_SETTING
            COMPATIBLE   | ONE     | DATA_UNAVAILABLE | MISSING_SETTING
            CONFLICT     | ONE     | DATA_UNAVAILABLE | MISSING_SETTING CONFLICTING_ROLL_MATERIAL

            UNKNOWN      | BOTH    | DATA_UNAVAILABLE | MISSING_SETTING ROLL_CATALOG_UNAVAILABLE
            EMPTY        | BOTH    | INFEASIBLE       | MISSING_SETTING NO_COMPATIBLE_ROLL
            INCOMPATIBLE | BOTH    | DATA_UNAVAILABLE | MISSING_SETTING
            COMPATIBLE   | BOTH    | DATA_UNAVAILABLE | MISSING_SETTING
            CONFLICT     | BOTH    | DATA_UNAVAILABLE | MISSING_SETTING CONFLICTING_ROLL_MATERIAL
            """)
    void aMissingSpecialWidthPolicyLeavesGeometryUnknown(CatalogState catalog, FeedState feeds,
                                                         String status, String codes) {
        var film = new OrderCalculator.Film(MATTE, 125, Optional.of("special"));
        var suppliedWidths = new OrderCalculator.RollWidths(decimal("330"), decimal("305"));
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(), suppliedWidths);
        var layout = geometry("324", "487", "310", "450");
        var result = PLANNER.plan(order(layout, selection),
                new ProductionPlanner.Technology(feeds.directions(), catalog.rows(film, "special")));

        assertMatrixOutcome(result.production(), status, codes);
        var production = assertInstanceOf(ProductionPlanner.Failed.class, result.production());
        var missingSettings = production.issues().stream().filter(issue -> issue.code() == MISSING_SETTING)
                .map(issue -> issue.field().orElseThrow()).toList();
        assertEquals(feeds == FeedState.UNKNOWN ? List.of("lamination.widthPolicy", "lamination.feedOrientation")
                : List.of("lamination.widthPolicy"), missingSettings);
        var commercial = result.commercial().orElseThrow();
        switch (feeds) {
            case UNKNOWN -> assertFailure(commercial, DATA_UNAVAILABLE, MISSING_SETTING, MISSING_SETTING);
            case NONE -> assertFailure(commercial, INFEASIBLE, MISSING_SETTING, FEED_ORIENTATION_UNSUPPORTED);
            case ONE, BOTH -> assertFailure(commercial, DATA_UNAVAILABLE, MISSING_SETTING);
        }
    }

    @Test
    void aSheetTooSmallForTheProductProvesInfeasibilityWithoutAnApprovedWidth() {
        var film = new OrderCalculator.Film(MATTE, 125, Optional.of("special"));
        var widths = new OrderCalculator.RollWidths(decimal("330"), decimal("305"));
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(), widths);
        var request = order(geometry("324", "487", "400", "500"), selection);
        var result = PLANNER.plan(request, new ProductionPlanner.Technology(Optional.empty(), Optional.empty()));

        assertFailure(result.production(), INFEASIBLE,
                MISSING_SETTING, MISSING_SETTING, ROLL_CATALOG_UNAVAILABLE, DOES_NOT_FIT);
        assertTrue(result.rollWidthWarning().isEmpty());
    }

    @ParameterizedTest(name = "approved width: {0}, feed: {1}, fits sheet: {2}")
    @CsvSource(delimiter = '|', textBlock = """
            true  | UNKNOWN | true  | DATA_UNAVAILABLE | MISSING_SETTING
            true  | UNKNOWN | false | INFEASIBLE       | MISSING_SETTING DOES_NOT_FIT
            true  | NONE    | true  | INFEASIBLE       | FEED_ORIENTATION_UNSUPPORTED
            true  | NONE    | false | INFEASIBLE       | FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            true  | ONE     | true  | PLANNED          | COMPATIBILITY_LAYOUT
            true  | ONE     | false | INFEASIBLE       | DOES_NOT_FIT
            false | UNKNOWN | true  | DATA_UNAVAILABLE | MISSING_SETTING MISSING_SETTING
            false | UNKNOWN | false | INFEASIBLE       | MISSING_SETTING MISSING_SETTING DOES_NOT_FIT
            false | NONE    | true  | INFEASIBLE       | MISSING_SETTING FEED_ORIENTATION_UNSUPPORTED
            false | NONE    | false | INFEASIBLE       | MISSING_SETTING FEED_ORIENTATION_UNSUPPORTED DOES_NOT_FIT
            false | ONE     | true  | DATA_UNAVAILABLE | MISSING_SETTING
            false | ONE     | false | INFEASIBLE       | MISSING_SETTING DOES_NOT_FIT
            """)
    void commercialDiagnosticsUseOnlyEstablishedGeometry(boolean approvedWidth, FeedState feeds, boolean fitsSheet,
                                                          String status, String codes) {
        var film = new OrderCalculator.Film(MATTE, 125);
        var specialFilm = new OrderCalculator.Film(MATTE, 125, Optional.of("special"));
        var widths = new OrderCalculator.RollWidths(decimal("330"), decimal("305"));
        var lamination = approvedWidth ? selection(film)
                : new OrderCalculator.RollLamination(specialFilm, Optional.empty(), Optional.empty(), widths);
        var layout = fitsSheet ? CARDS : geometry("324", "487", "400", "500");
        var technology = new ProductionPlanner.Technology(feeds.directions(), Optional.empty());

        for (var orientations : List.of(Set.of(AS_GIVEN, ROTATED_90), Set.of(AS_GIVEN), Set.of(ROTATED_90))) {
            var result = PLANNER.plan(order(withProductOrientations(layout, orientations), lamination), technology);
            var commercial = result.commercial().orElseThrow();
            var expectedCodes = List.of(codes.split(" ")).stream().map(CalculationIssue.Code::valueOf).toList();
            if (status.equals("PLANNED")) {
                var plan = planned(commercial);
                assertEquals(expectedCodes, plan.warnings().stream().map(CalculationIssue::code).toList());
                assertTrue(orientations.contains(plan.plan().layout().productOrientation()));
                assertDecimal("330", verifiedLamination(plan).roll().widthMm());
                assertTrue(plan.productionMaterial().isEmpty());
                assertFailure(result.production(), DATA_UNAVAILABLE, ROLL_CATALOG_UNAVAILABLE);
            } else {
                assertFailure(commercial, ProductionPlanner.FailureKind.valueOf(status),
                        expectedCodes.toArray(CalculationIssue.Code[]::new));
                var missingFields = ((ProductionPlanner.Failed) commercial).issues().stream()
                        .filter(issue -> issue.code() == MISSING_SETTING).map(issue -> issue.field().orElseThrow()).toList();
                var expectedFields = new ArrayList<String>();
                if (!approvedWidth) {
                    expectedFields.add("lamination.widthPolicy");
                }
                if (feeds == FeedState.UNKNOWN) {
                    expectedFields.add("lamination.feedOrientation");
                }
                assertEquals(expectedFields, missingFields);
            }
        }
    }

    @Test
    void unknownFeedKeepsACommercialPlanUnresolvedIfDirectFeedCouldWork() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var layout = geometry("324", "487", "310", "450");
        var request = order(layout, selection(film));
        var unknown = new ProductionPlanner.Technology(Optional.empty(), Optional.empty());
        var result = PLANNER.plan(request, unknown);

        assertFailure(result.commercial().orElseThrow(), DATA_UNAVAILABLE, MISSING_SETTING);
        assertFailure(result.production(), INFEASIBLE, MISSING_SETTING, ROLL_CATALOG_UNAVAILABLE, DOES_NOT_FIT);
        var direct = PLANNER.plan(request, technology(LONG_FEED));
        assertGrid(planned(direct.commercial().orElseThrow()).plan(), AS_GIVEN, 1, 1, RUN);
        var rotated = PLANNER.plan(request, technology(List.of(ROTATED_90)));
        assertFailure(rotated.commercial().orElseThrow(), INFEASIBLE, DOES_NOT_FIT);
        var forcedRotation = order(withProductOrientations(layout, Set.of(ROTATED_90)), selection(film));
        assertFailure(PLANNER.plan(forcedRotation, unknown).commercial().orElseThrow(),
                INFEASIBLE, MISSING_SETTING, DOES_NOT_FIT);
    }

    @Test
    void commercialGeometryUsesOnlyTheApprovedSpecialWidth() {
        var film = new OrderCalculator.Film(MATTE, 125, Optional.of("special"));
        var widths = new OrderCalculator.RollWidths(decimal("305"), decimal("300"));
        var request = order(geometry("324", "487", "310", "450"),
                new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(), widths));
        var unapproved = new ProductionPlanner.Technology(Optional.empty(), Optional.empty());
        var approved = new ProductionPlanner.Technology(Optional.empty(), Optional.empty(), Map.of(film, widths));

        assertFailure(PLANNER.plan(request, unapproved).commercial().orElseThrow(),
                DATA_UNAVAILABLE, MISSING_SETTING, MISSING_SETTING);
        assertFailure(PLANNER.plan(request, approved).commercial().orElseThrow(),
                INFEASIBLE, MISSING_SETTING, DOES_NOT_FIT);
    }

    @ParameterizedTest
    @EnumSource(LaminateSpecification.DensityStatus.class)
    void orderMassUsesTheBoundActualDensityEvenWhenTheRequestHasAnOlderSpecification(
            LaminateSpecification.DensityStatus status) {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var stale = stock(film, "305", "actual", 0, "100", density("70", CONFIRMED));
        var actual = stock(film, "305", "actual", 0, "100", density("35.5", status));
        var selection = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.of(stale.material()));
        var request = withPaper(selection);
        var planning = PLANNER.plan(request, technology(LONG_FEED, actual));
        var production = planned(planning.production());
        var commercial = planned(planning.commercial().orElseThrow());
        var result = orderResult(request, planning);
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());

        assertSame(actual.material(), production.plan().productionMaterial().orElseThrow());
        assertSame(actual.material(), production.productionMaterial().orElseThrow());
        assertSame(stale.material(), selection.productionMaterial().orElseThrow());
        assertTrue(commercial.plan().productionMaterial().isEmpty());
        assertGrid(production.plan(), ROTATED_90, 3, 9, 3);
        assertGrid(commercial.plan(), AS_GIVEN, 6, 5, 2);
        assertDecimal("891210", verifiedLamination(production).filmConsumedBothSidesMm2());
        assertDecimal("642840", verifiedLamination(commercial).filmConsumedBothSidesMm2());
        assertAvailableMass(mass.paper(), "81", CONFIRMED);
        assertAvailableMass(mass.laminate(), "19.17", status);
        assertAvailableMass(mass.total(), "100.17", status);
    }

    @Test
    void actualMissingDensityDoesNotReuseStaleDensityAndAnUnconfirmedPlanRemainsUnavailable() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var stale = stock(film, "305", "actual", 0, "100", density("70", CONFIRMED));
        var actual = stock(film, "305", "actual", 0);
        var request = withPaper(new OrderCalculator.RollLamination(film, Optional.empty(), Optional.of(stale.material())));
        var resolved = PLANNER.plan(request, technology(LONG_FEED, actual));
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, orderResult(request, resolved).mass());
        var missing = new FinishedOrderMass.DataUnavailable(FinishedOrderMass.UnavailableReason.MISSING_AREAL_DENSITY);
        assertAvailableMass(mass.paper(), "81", CONFIRMED);
        assertEquals(missing, mass.laminate());
        assertEquals(missing, mass.total());

        var noProduction = PLANNER.plan(request, technology(LONG_FEED));
        var unconfirmed = assertInstanceOf(FinishedOrderMass.Calculated.class, orderResult(request, noProduction).mass());
        assertAvailableMass(unconfirmed.paper(), "81", CONFIRMED);
        assertEquals(new FinishedOrderMass.DataUnavailable(FinishedOrderMass.UnavailableReason.ROLL_COVERAGE_UNCONFIRMED),
                unconfirmed.total());
    }

    @Test
    void plannedRejectsAnIncompatibleSpecificationOnItsPublicBoundary() {
        var film = new OrderCalculator.Film(GLOSSY, 125);
        var actual = stock(film, "305", "actual", 0, "100", density("35.5", CONFIRMED));
        var result = PLANNER.plan(order(CARDS, selection(film)), technology(LONG_FEED, actual));
        var plan = planned(result.production()).plan();
        var wrongWidth = stock(film, "330", "actual", 0).material();
        var wrongThickness = stock(new OrderCalculator.Film(GLOSSY, 250), "305", "actual", 0).material();
        var wrongSurface = stock(new OrderCalculator.Film(MATTE, 125), "305", "actual", 0).material();
        var wrongKey = stock(film, "305", "other", 0).material();
        var wrongDensity = stock(film, "305", "actual", 0, "100", density("70", CONFIRMED)).material();
        for (var material : List.of(wrongWidth, wrongThickness, wrongSurface, wrongKey, wrongDensity)) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ProductionPlanner.Planned(plan, Optional.of(material), List.of()));
        }
        var pass = new OrderCalculator.RollPass(actual.material().roll(), film.surface(), AS_GIVEN);
        assertThrows(IllegalArgumentException.class,
                () -> new OrderCalculator.Plan(plan.layout(), RUN, 3, Optional.of(pass), Optional.of(wrongWidth)));
        var equivalent = stock(film, "305.0", "actual", 0, "100.00", density("35.500", CONFIRMED));
        assertSame(actual.material(), new ProductionPlanner.Planned(plan, Optional.of(equivalent.material()), List.of())
                .productionMaterial().orElseThrow());
    }

    @Test
    void invalidOrderInputIsReportedBeforeMissingTechnology() {
        var film = new OrderCalculator.Film(MATTE, 125);
        var base = order(CARDS, selection(film));
        var invalidDensity = new FinishedOrderMass.PaperDensity(BigDecimal.ZERO, LaminateSpecification.DensityStatus.CONFIRMED);
        var request = new OrderCalculator.Request(base.layout(), base.quantity(), base.paperTariffPositionKey(),
                Optional.of(invalidDensity), base.chroma(), base.lamination(), base.operationsPerProduct(), base.tariffs(),
                base.longSheetRule(), base.requestedPriceBasis());
        var result = PLANNER.plan(request, new ProductionPlanner.Technology(Optional.empty(), Optional.empty()));
        assertFailure(result.production(), INVALID_INPUT, INVALID_VALUE);
        assertFailure(result.commercial().orElseThrow(), INVALID_INPUT, INVALID_VALUE);
    }

    private static void assertGrid(OrderCalculator.Plan plan, LayoutInput.Orientation orientation,
                                   int columns, int rows, int sheets) {
        assertEquals(orientation, plan.layout().productOrientation());
        assertEquals(columns, plan.layout().columns());
        assertEquals(rows, plan.layout().rows());
        assertEquals((long) columns * rows, plan.layout().capacity());
        assertEquals(sheets, plan.requiredSheets());
        assertEquals(RUN, plan.quantity());
    }

    private static void assertFailure(ProductionPlanner.Outcome outcome, ProductionPlanner.FailureKind kind,
                                      CalculationIssue.Code... codes) {
        var failure = assertInstanceOf(ProductionPlanner.Failed.class, outcome);
        assertEquals(kind, failure.kind());
        assertEquals(List.of(codes), failure.issues().stream().map(CalculationIssue::code).toList());
    }

    private static void assertMatrixOutcome(ProductionPlanner.Outcome outcome, String status, String codes) {
        var expectedCodes = List.of(codes.split(" ")).stream().map(CalculationIssue.Code::valueOf).toList();
        if (status.equals("PLANNED")) {
            var production = planned(outcome);
            assertEquals(expectedCodes, production.warnings().stream().map(CalculationIssue::code).toList());
            assertGrid(production.plan(), ROTATED_90, 3, 9, 3);
            assertEquals("compatible", production.productionMaterial().orElseThrow().roll().materialKey());
            assertDecimal("305", verifiedLamination(production).roll().widthMm());
        } else {
            assertFailure(outcome, ProductionPlanner.FailureKind.valueOf(status),
                    expectedCodes.toArray(CalculationIssue.Code[]::new));
        }
    }

    private enum CatalogState {
        UNKNOWN, EMPTY, INCOMPATIBLE, COMPATIBLE, CONFLICT, MIXED;

        Optional<List<ProductionPlanner.AvailableRoll>> rows(OrderCalculator.Film film, String key) {
            var compatible = stock(film, "305", film.specialMaterialKey().orElse("compatible"), 0);
            var first = stock(film, "305", key, 0, "100", density("35.5", CONFIRMED));
            var second = stock(film, "305", key, 0, "100", density("70", CONFIRMED));
            return switch (this) {
                case UNKNOWN -> Optional.empty();
                case EMPTY -> Optional.of(List.of());
                case INCOMPATIBLE -> Optional.of(List.of(stock(film, "330", key, 0)));
                case COMPATIBLE -> Optional.of(List.of(compatible));
                case CONFLICT -> Optional.of(List.of(first, second));
                case MIXED -> Optional.of(List.of(first, compatible, second));
            };
        }
    }

    private enum FeedState {
        UNKNOWN, NONE, ONE, BOTH;

        Optional<List<LayoutInput.Orientation>> directions() {
            return switch (this) {
                case UNKNOWN -> Optional.empty();
                case NONE -> Optional.of(List.of());
                case ONE -> Optional.of(LONG_FEED);
                case BOTH -> Optional.of(List.of(ROTATED_90, AS_GIVEN));
            };
        }
    }

    private enum GeometryState { UNDETERMINED, FITS, TOO_WIDE }

    private static RollLaminationEngine.Plan verifiedLamination(ProductionPlanner.Planned planned) {
        var result = planned.plan().lamination().orElseThrow();
        var coverage = result.products().orElseThrow();
        assertEquals(planned.plan().layout().capacity(), coverage.positionsPerSheet());
        assertEquals(coverage.positionsPerSheet(), coverage.fullyCoveredPositionsPerSheet());
        return result;
    }

    private static ProductionPlanner.Planned planned(ProductionPlanner.Outcome outcome) {
        return assertInstanceOf(ProductionPlanner.Planned.class, outcome);
    }

    private static ProductionPlanner.Technology technology(List<LayoutInput.Orientation> feeds,
                                                            ProductionPlanner.AvailableRoll... rolls) {
        return new ProductionPlanner.Technology(Optional.of(feeds), Optional.of(List.of(rolls)));
    }

    private static ProductionPlanner.AvailableRoll stock(OrderCalculator.Film film, String width, String key, int priority) {
        return stock(film, width, key, priority, "10", Optional.empty());
    }

    private static ProductionPlanner.AvailableRoll stock(OrderCalculator.Film film, String width, String key, int priority,
            String length, Optional<LaminateSpecification.ArealDensity> density) {
        var roll = new RollLaminationEngine.Roll(key, decimal(width), film.thicknessMicrons());
        var material = new LaminateSpecification(roll, Optional.empty(), Optional.empty(), key, decimal(length),
                film.surface(), density);
        return new ProductionPlanner.AvailableRoll(material, priority);
    }

    private static Optional<LaminateSpecification.ArealDensity> density(String grams, LaminateSpecification.DensityStatus status) {
        return Optional.of(new LaminateSpecification.ArealDensity(decimal(grams), "synthetic", status));
    }

    private static OrderCalculator.Request withPaper(OrderCalculator.Lamination lamination) {
        return new OrderCalculator.Request(CARDS, RUN, "test-paper",
                Optional.of(new FinishedOrderMass.PaperDensity(decimal("300"), CONFIRMED)), Pricing.Chroma.COLOR_ONE_SIDE,
                lamination, Map.of(), new OrderCalculator.UnavailableTariffs(List.of(MISSING_PRICE)), Optional.empty(),
                Pricing.PriceBasis.PRODUCTION);
    }

    private static OrderCalculator.Result orderResult(OrderCalculator.Request request, ProductionPlanner.Result planning) {
        return new OrderCalculator.Result(request, asOrderVariant(planning.production()),
                planning.commercial().map(ProductionPlannerTest::asOrderVariant));
    }

    private static OrderCalculator.Variant asOrderVariant(ProductionPlanner.Outcome outcome) {
        if (outcome instanceof ProductionPlanner.Planned planned) {
            return new OrderCalculator.Planned(planned.plan(), new OrderCalculator.Unpriced(List.of(MISSING_PRICE)));
        }
        return new OrderCalculator.NoPlan(assertInstanceOf(ProductionPlanner.Failed.class, outcome).issues());
    }

    private static void assertAvailableMass(FinishedOrderMass.Measurement measurement, String grams,
                                            LaminateSpecification.DensityStatus status) {
        var available = assertInstanceOf(FinishedOrderMass.Available.class, measurement);
        assertDecimal(grams, available.grams());
        assertEquals(status, available.densityStatus());
    }

    private static OrderCalculator.RollLamination selection(OrderCalculator.Film film) {
        return new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
    }

    private static OrderCalculator.Request order(LayoutInput layout, OrderCalculator.Lamination lamination) {
        return new OrderCalculator.Request(layout, RUN, "test-paper", Optional.empty(), Pricing.Chroma.COLOR_ONE_SIDE,
                lamination, Map.of(), new OrderCalculator.UnavailableTariffs(List.of(MISSING_PRICE)), Optional.empty(),
                Pricing.PriceBasis.PRODUCTION);
    }

    private static LayoutInput geometry(String sheetWidth, String sheetHeight, String width, String height) {
        var zero = BigDecimal.ZERO;
        var edges = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        var settings = new LayoutInput.Settings(edges, edges, edges, decimal("2.5"), Set.of(AS_GIVEN),
                Set.of(AS_GIVEN, ROTATED_90));
        return new LayoutInput(new LayoutInput.SheetSize(decimal(sheetWidth), decimal(sheetHeight)),
                new LayoutInput.ProductSize(decimal(width), decimal(height)), settings);
    }

    private static LayoutInput withProductOrientations(LayoutInput layout, Set<LayoutInput.Orientation> orientations) {
        var settings = layout.settings();
        return new LayoutInput(layout.sheet(), layout.product(),
                new LayoutInput.Settings(settings.printMargins(), settings.bleed(), settings.cutMarkReserve(),
                        settings.cutMarkIntervalMm(), settings.allowedFeedOrientations(), orientations));
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, decimal(expected).compareTo(actual), actual::toPlainString);
    }
}
