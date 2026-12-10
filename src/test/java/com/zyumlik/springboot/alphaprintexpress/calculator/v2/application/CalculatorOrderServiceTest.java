package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.config.CalculatorTechnologyConfiguration;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.ESTIMATED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.Operation.CUTTING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.COMMERCIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.PRODUCTION;
import static org.junit.jupiter.api.Assertions.*;

class CalculatorOrderServiceTest {
    private static final String PREFIX = "ape.calculator-v2.technology.";
    private static final String PAPER_KEY = "paper_prices:8";
    private static final String MATTE_NAME = "Матовая рулонная";
    private static final String SPECIAL_ALIAS = "Synthetic exact alias";
    private static final ApplicationContextRunner CONTEXT = new ApplicationContextRunner()
            .withUserConfiguration(CalculatorTechnologyConfiguration.class);
    private static final CalculateOrderCommand.SpecialFilm SILK = new CalculateOrderCommand.SpecialFilm("silk-feel", d("28"));
    private static CalculatorTechnologySnapshot approved;

    @BeforeAll
    static void readApprovedTechnology() {
        CONTEXT.run(context -> approved = context.getBean(CalculatorTechnologySource.class).snapshot());
    }

    @Test
    void springSingletonUsesOneSnapshotOfEachInputAndPricesStayBoundToTheirOrder() {
        var fixtures = new Fixtures();
        CONTEXT.withUserConfiguration(CalculatorOrderService.class)
                .withBean(CalculatorTechnologySource.class, () -> fixtures::snapshot)
                .withBean(TariffSource.class, () -> fixtures::lookup)
                .run(context -> {
                    var singleton = context.getBean(CalculatorOrderService.class);
                    var command = cardCommand();
                    var order = calculated(singleton.calculate(command.command(), Optional.empty()));
                    assertSame(singleton, context.getBean(CalculatorOrderService.class));
                    var actual = planned(order.production());
                    var estimate = planned(order.commercial().orElseThrow());
                    assertEquals(3, actual.plan().requiredSheets());
                    assertEquals(2, estimate.plan().requiredSheets());
                    assertSame(priced(actual).tariffs(), priced(estimate).tariffs());
                    decimal("120", order.selectedTotals().orElseThrow().totalRubles());
                    var switched = order.withPriceBasis(COMMERCIAL);
                    decimal("102", switched.selectedTotals().orElseThrow().totalRubles());
                    assertSame(actual, switched.production());
                    assertSame(estimate, switched.commercial().orElseThrow());
                    assertSame(order.rollWidthWarning().orElseThrow(), switched.rollWidthWarning().orElseThrow());
                    assertEquals(Map.of("assumedWidthMm", "330", "actualWidthMm", "305"),
                            switched.rollWidthWarning().orElseThrow().parameters());
                    assertEquals(order.mass(), switched.mass());
                    var mass = mass(switched);
                    assertMass("81", CONFIRMED, mass.paper());
                    assertMass("74.25", ESTIMATED, mass.laminate());
                    assertMass("155.25", ESTIMATED, mass.total());
                    assertEquals(1, fixtures.snapshots);
                    assertEquals(1, fixtures.queries.size());
                    assertEquals(new TariffLookup.FilmChoice(MATTE_NAME, 125), fixtures.queries.get(0).film().orElseThrow());

                    fixtures.paperRubles = "20";
                    command.quantity = d("30");
                    var next = calculated(singleton.calculate(command.command(), Optional.empty()));
                    assertEquals(2, fixtures.snapshots);
                    assertEquals(2, fixtures.queries.size());
                    assertEquals(30, next.request().quantity());
                    assertNotSame(order.request().tariffs(), next.request().tariffs());
                    decimal("120", order.selectedTotals().orElseThrow().totalRubles());
                    assertMass("40.5", CONFIRMED, mass(next).paper());
                });
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,STANDARD", "STANDARD,AGENCY", "PRO,STANDARD", "PRO,AGENCY"})
    void unprintedCardsWithCuttingUseOnlyRequiredRates(PricingEngine.Mode mode, TariffContext.Type type) {
        var fixtures = new Fixtures();
        fixtures.printRubles = "-1"; // A corrupt unused tariff must not be used, even in a preloaded catalog.
        var input = unprintedCards();
        input.mode = mode;
        input.type = type;
        input.lamination = new CalculateOrderCommand.NoLamination();
        input.operations = Map.of(CUTTING, d("1"), Pricing.Operation.DRILLING, d("0"));
        var result = fixtures.calculate(input);
        assertEquals(30, planned(result.production()).plan().layout().capacity());
        assertEquals(2, planned(result.production()).plan().requiredSheets());
        var costs = breakdown(result.production());
        assertEquals(BigDecimal.ZERO, costs.printingRubles());
        assertTrue(costs.printingTiers().isEmpty());
        decimal("20", costs.paperRubles());
        decimal("60", costs.finishingRubles().get(CUTTING));
        assertTotals(result, "80", "1.30", "78");
        assertMass("81", CONFIRMED, mass(result).total());
        assertEquals(1, fixtures.snapshots);
        var query = fixtures.queries.get(0);
        assertEquals(1, fixtures.queries.size());
        assertEquals(type, query.type());
        assertEquals(Pricing.Chroma.NO_PRINTING, query.chroma());
        assertTrue(query.film().isEmpty());
        assertEquals(Set.of(CUTTING), query.finishing());
    }

    @Test
    void unprintedLaminatedCardsKeepIndependentPricesAndTheActualMassAcrossSelection() {
        var fixtures = new Fixtures();
        var result = fixtures.calculate(unprintedCards());
        var actual = planned(result.production());
        var estimate = planned(result.commercial().orElseThrow());
        assertEquals(27, actual.plan().layout().capacity());
        assertEquals(3, actual.plan().requiredSheets());
        assertEquals(30, estimate.plan().layout().capacity());
        assertEquals(2, estimate.plan().requiredSheets());
        assertSame(priced(actual).tariffs(), priced(estimate).tariffs());
        decimal("305", actual.plan().productionMaterial().orElseThrow().roll().widthMm());
        decimal("330", estimate.plan().lamination().orElseThrow().roll().widthMm());
        assertTrue(breakdown(actual).printingTiers().isEmpty());
        assertTrue(breakdown(estimate).printingTiers().isEmpty());
        assertTotals(result, "108", "1.80", "108");
        var switched = result.withPriceBasis(COMMERCIAL);
        assertTotals(switched, "92", "1.50", "90");
        var warning = result.rollWidthWarning().orElseThrow();
        assertEquals(Map.of("assumedWidthMm", "330", "actualWidthMm", "305"), warning.parameters());
        assertSame(actual, switched.production());
        assertSame(estimate, switched.commercial().orElseThrow());
        assertSame(warning, switched.rollWidthWarning().orElseThrow());
        assertEquals(result.mass(), switched.mass());
        var mass = mass(switched);
        assertMass("81", CONFIRMED, mass.paper());
        assertMass("74.25", ESTIMATED, mass.laminate());
        assertMass("155.25", ESTIMATED, mass.total());
        assertEquals(1, fixtures.snapshots);
        assertEquals(1, fixtures.queries.size());
    }

    @ParameterizedTest
    @CsvSource({"10,10,9.90", "0,0,0"})
    void supportsPaperOnlyAndAValidZeroQuote(String rate, String raw, String total) {
        var fixtures = new Fixtures();
        fixtures.paperRubles = rate;
        fixtures.printing = false;
        var input = new Input();
        input.chroma = Pricing.Chroma.NO_PRINTING;
        var result = fixtures.calculate(input);
        var costs = breakdown(result.production());
        assertTrue(costs.printingTiers().isEmpty());
        assertTrue(costs.finishingRubles().isEmpty());
        assertTrue(costs.laminationTier().isEmpty());
        decimal(raw, result.selectedTotals().orElseThrow().rawTotalRubles());
        decimal(total, result.selectedTotals().orElseThrow().totalRubles());
        assertTrue(fixtures.queries.get(0).finishing().isEmpty());
    }

    @Test
    void unprintedLongSheetUsesIndependentFactorsAndAuthorizedProOverride() {
        var fixtures = new Fixtures();
        var input = unprintedCards();
        input.quantity = d("1440");
        input.sheet = dimensions("324", "488");
        input.mode = PricingEngine.Mode.PRO;
        var result = fixtures.calculate(input);
        assertEquals(54, planned(result.production()).plan().requiredSheets());
        assertEquals(48, planned(result.commercial().orElseThrow()).plan().requiredSheets());
        decimal("1.5", breakdown(result.production()).longSheetMultiplier());
        decimal("2", breakdown(result.commercial().orElseThrow()).longSheetMultiplier());

        input.multiplier = Optional.of(d("1.75"));
        var rejected = fixtures.service((principal, action) ->
                action != CalculatorAccessPolicy.Action.MANUAL_LONG_SHEET_MULTIPLIER)
                .calculate(input.command(), Optional.empty());
        assertRejected(rejected, CalculateOrderResult.Reason.ACCESS_DENIED, "access");
        assertEquals(1, fixtures.snapshots);
        assertEquals(1, fixtures.queries.size());
        var manual = fixtures.calculate(input);
        decimal("1.75", breakdown(manual.production()).longSheetMultiplier());
        decimal("1.75", breakdown(manual.commercial().orElseThrow()).longSheetMultiplier());
        decimal("1440", breakdown(manual.production()).finishingRubles().get(CUTTING));
        assertEquals(2, fixtures.queries.size());
    }

    @Test
    void unprintedOrderKeepsPhysicalResultsWhenARequiredFinishingRateIsUnavailable() {
        var fixtures = new Fixtures();
        fixtures.printing = false;
        var input = unprintedCards();
        input.operations = Map.of(CUTTING, d("1"), Pricing.Operation.CREASING, d("2"));
        var result = fixtures.calculate(input);
        var finishing = breakdown(result.production()).finishingRubles();
        assertEquals(Set.of(CUTTING, Pricing.Operation.CREASING), finishing.keySet());
        decimal("60", finishing.get(CUTTING));
        decimal("30", finishing.get(Pricing.Operation.CREASING));

        fixtures.finishing = false;
        result = fixtures.calculate(input);
        assertEquals(3, planned(result.production()).plan().requiredSheets());
        assertEquals(2, planned(result.commercial().orElseThrow()).plan().requiredSheets());
        assertEquals(MISSING_RATE, firstIssue(result.production()).code());
        assertTrue(result.selectedTotals().isEmpty());
        assertTrue(result.withPriceBasis(COMMERCIAL).selectedTotals().isEmpty());
        assertMass("155.25", ESTIMATED, mass(result).total());
    }

    private static Input unprintedCards() {
        var input = cardCommand();
        input.chroma = Pricing.Chroma.NO_PRINTING;
        input.product = dimensions("90", "50");
        return input;
    }

    private static void assertTotals(OrderCalculator.Result result, String raw, String perUnit, String total) {
        var amounts = result.selectedTotals().orElseThrow();
        decimal(raw, amounts.rawTotalRubles());
        decimal(perUnit, amounts.pricePerProductRubles());
        decimal(total, amounts.totalRubles());
    }

    @Test
    void roundsThreeUnlaminatedProductsUsingExactDecimals() {
        var fixtures = new Fixtures();
        fixtures.paperRubles = "0.50";
        fixtures.printRubles = "0.25";
        var totals = fixtures.calculate(new Input()).selectedTotals().orElseThrow();
        decimal("0.75", totals.rawTotalRubles());
        decimal("0.30", totals.pricePerProductRubles());
        decimal("0.90", totals.totalRubles());
        assertTrue(fixtures.queries.get(0).film().isEmpty());
        assertTrue(fixtures.queries.get(0).finishing().isEmpty());
    }

    @Test
    void resolvesTiersAndLongSheetMultipliersIndependentlyForBothPlans() {
        var fixtures = new Fixtures();
        var input = cardCommand();
        input.quantity = d("700");
        var order = fixtures.calculate(input);
        assertEquals(26, planned(order.production()).plan().requiredSheets());
        assertEquals(24, planned(order.commercial().orElseThrow()).plan().requiredSheets());
        assertEquals(25, breakdown(order.production()).laminationTier().orElseThrow().minimumSheets());
        assertEquals(10, breakdown(order.commercial().orElseThrow()).laminationTier().orElseThrow().minimumSheets());

        input.quantity = d("1440");
        input.sheet = dimensions("324", "488");
        input.mode = PricingEngine.Mode.PRO;
        order = fixtures.calculate(input);
        assertEquals(54, planned(order.production()).plan().requiredSheets());
        assertEquals(48, planned(order.commercial().orElseThrow()).plan().requiredSheets());
        decimal("1.5", breakdown(order.production()).longSheetMultiplier());
        decimal("2", breakdown(order.commercial().orElseThrow()).longSheetMultiplier());
    }

    @ParameterizedTest
    @CsvSource({"324,487,AS_GIVEN", "487,324,ROTATED_90"})
    void feedsShortEdgeFirstEvenWhenProductOrientationIsForced(String width, String height,
                                                               LayoutInput.Orientation expectedFeed) {
        var input = cardCommand();
        input.sheet = dimensions(width, height);
        input.mode = PricingEngine.Mode.PRO;
        input.orientation = Optional.of(LayoutInput.Orientation.AS_GIVEN);
        var order = new Fixtures().calculate(input);
        assertEquals(Set.of(LayoutInput.Orientation.AS_GIVEN), order.request().layout().settings().allowedProductOrientations());
        var plan = planned(order.production()).plan();
        assertEquals(expectedFeed, plan.lamination().orElseThrow().feedOrientation());
        assertEquals(new LayoutInput.SheetSize(d(width), d(height)), plan.layout().sheet());
        var lamination = plan.lamination().orElseThrow();
        var sheet = plan.layout().sheet();
        decimal("324", lamination.feedOrientation() == LayoutInput.Orientation.AS_GIVEN ? sheet.widthMm() : sheet.heightMm());
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,STANDARD,false", "STANDARD,AGENCY,true", "PRO,STANDARD,true", "PRO,AGENCY,false"})
    void publicPolicyAcceptsBothModesAndListsForAnonymousOrAuthenticatedVisitors(PricingEngine.Mode mode,
                                                                                TariffContext.Type type,
                                                                                boolean authenticated) {
        var fixtures = new Fixtures();
        var input = new Input();
        input.mode = mode;
        input.type = type;
        var principal = authenticated ? Optional.<Principal>of(() -> "test operator") : Optional.<Principal>empty();
        CONTEXT.withUserConfiguration(CalculatorOrderService.class)
                .withBean(TariffSource.class, () -> fixtures::lookup)
                .run(context -> {
                    var result = calculated(context.getBean(CalculatorOrderService.class).calculate(input.command(), principal));
                    assertTrue(result.selectedTotals().isPresent());
                    assertEquals(type, fixtures.queries.get(0).type());
                });
    }

    @Test
    void authorizesAndPassesActualProOverridesToCore() {
        var fixtures = new Fixtures();
        var principal = Optional.<Principal>of(() -> "test operator");
        var actions = new ArrayList<CalculatorAccessPolicy.Action>();
        var service = fixtures.service((user, action) -> {
            assertSame(principal, user);
            actions.add(action);
            return true;
        });
        var input = cardCommand();
        input.mode = PricingEngine.Mode.PRO;
        input.type = TariffContext.Type.AGENCY;
        input.sheet = dimensions("324", "488");
        input.interval = d("2.5");
        input.lamination = new CalculateOrderCommand.OrdinaryFilm(MATTE, d("32"));
        input.roll = Optional.of(d("305.00"));
        input.orientation = Optional.of(LayoutInput.Orientation.ROTATED_90);
        input.multiplier = Optional.of(d("1.75"));
        var result = calculated(service.calculate(input.command(), principal));
        assertEquals(Set.of(CalculatorAccessPolicy.Action.values()), Set.copyOf(actions));
        var production = planned(result.production());
        assertTrue(result.commercial().isEmpty());
        assertTrue(result.rollWidthWarning().isEmpty());
        decimal("305", production.plan().lamination().orElseThrow().roll().widthMm());
        decimal("1.75", breakdown(production).longSheetMultiplier());
        assertEquals(Set.of(LayoutInput.Orientation.ROTATED_90),
                result.request().layout().settings().allowedProductOrientations());
    }

    @Test
    void rejectsEveryDeniedActionBeforeReadingSources() {
        for (var action : CalculatorAccessPolicy.Action.values()) {
            var fixtures = new Fixtures();
            var input = cardCommand();
            input.mode = PricingEngine.Mode.PRO;
            input.type = TariffContext.Type.AGENCY;
            input.sheet = dimensions("324", "487");
            input.interval = d("2.5");
            input.roll = Optional.of(d("305"));
            input.orientation = Optional.of(LayoutInput.Orientation.AS_GIVEN);
            input.multiplier = Optional.of(d("2"));
            var service = fixtures.service((principal, requested) -> action != requested);
            assertRejected(service.calculate(input.command(), Optional.empty()), CalculateOrderResult.Reason.ACCESS_DENIED, "access");
            assertEquals(0, fixtures.snapshots);
            assertTrue(fixtures.queries.isEmpty());
        }
    }

    @Test
    void standardCannotSendAnyManualOverrideEvenWhenPolicyIsPublic() {
        List<Consumer<Input>> overrides = List.of(input -> input.roll = Optional.of(d("330")),
                input -> input.orientation = Optional.of(LayoutInput.Orientation.AS_GIVEN),
                input -> input.multiplier = Optional.of(d("2")),
                input -> input.sheet = dimensions("324", "487"), input -> input.interval = d("2.5"));
        for (var override : overrides) {
            var fixtures = new Fixtures();
            var input = cardCommand();
            override.accept(input);
            assertRejected(fixtures.service().calculate(input.command(), Optional.empty()),
                    CalculateOrderResult.Reason.ACCESS_DENIED, "access");
            assertEquals(0, fixtures.snapshots);
            assertTrue(fixtures.queries.isEmpty());
        }
    }

    @Test
    void standardCannotBypassManualSheetAndIntervalRulesThroughAReplacementPolicy() {
        var fixtures = new Fixtures();
        CalculatorAccessPolicy permissive = new CalculatorAccessPolicy() {
            @Override
            public boolean permits(Optional<Principal> who, Action action) {
                return true;
            }

            @Override
            public boolean permitsCalculation(Optional<Principal> who, PricingEngine.Mode mode,
                                             TariffContext.Type type, Set<ManualOverride> overrides) {
                return true;
            }
        };
        var service = fixtures.service(permissive);
        var input = new Input();
        input.sheet = dimensions("324", "487");
        assertRejected(service.calculate(input.command(), Optional.empty()), CalculateOrderResult.Reason.ACCESS_DENIED, "access");
        input.sheet = null;
        input.interval = d("2.50");
        assertRejected(service.calculate(input.command(), Optional.empty()), CalculateOrderResult.Reason.ACCESS_DENIED, "access");
        assertEquals(0, fixtures.snapshots);
        assertTrue(fixtures.queries.isEmpty());
    }

    @Test
    void primarySheetRequiresKnownPaperEvenWhenTheProductFits() {
        var fixtures = new Fixtures();
        var input = unprintedCards();
        var original = fixtures.calculate(input);
        assertEquals(30, planned(original.commercial().orElseThrow()).plan().layout().capacity());
        input.quantity = d("60000");
        input.type = TariffContext.Type.AGENCY;
        fixtures.readFailure = Optional.of(new CalculationIssue(RATE_READ_FAILED, Optional.of("tariffs"), Map.of()));
        var rejected = assertInstanceOf(CalculateOrderResult.Rejected.class,
                fixtures.service((principal, action) -> true).calculate(input.command(), Optional.empty()));
        assertEquals(CalculateOrderResult.Reason.PAPER_PROFILE_UNAVAILABLE, rejected.reason());
        assertEquals(List.of(RATE_READ_FAILED), rejected.issues().stream().map(CalculationIssue::code).toList());
        assertEquals(2, fixtures.snapshots);
        assertEquals(2, fixtures.queries.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "2147483648"})
    void rejectsInvalidQuantitiesWithoutReadingRates(String quantity) {
        var input = new Input();
        input.quantity = d(quantity);
        rejectedBeforeTariff(input, "quantity");
    }

    @ParameterizedTest
    @ValueSource(strings = {"paper_prices:0", "paper_prices:+8", "paper_prices:08", "paper_prices:2147483648", "papers:8", "8"})
    void rejectsMalformedPaperKeys(String key) {
        var input = new Input();
        input.paper = new CalculateOrderCommand.PaperSelection(key, Optional.empty(), Optional.empty());
        rejectedBeforeTariff(input, "paper.key");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void rejectsMalformedDimensionsIntervalsOperationsAndFilmBeforeReadingRates() {
        invalid(input -> input.sheet = dimensions("0", "487"), "sheet.widthMm");
        invalid(input -> input.sheet = dimensions("324", "-1"), "sheet.heightMm");
        invalid(input -> input.product = dimensions("-1", "90"), "product.widthMm");
        invalid(input -> input.product = dimensions("50", "0"), "product.heightMm");
        invalid(input -> input.interval = d("-0.1"), "intervalMm");
        invalid(input -> input.chroma = null, "chroma");
        invalid(input -> input.operations = (Map) Map.of("unknown", d("1")), "operations");
        invalid(input -> input.operations = Map.of(Pricing.Operation.DRILLING, d("1.5")), "operations.DRILLING");
        invalid(input -> input.operations = Map.of(Pricing.Operation.DRILLING, d("-1")), "operations.DRILLING");
        invalid(input -> input.operations = Map.of(CUTTING, d("2")), "operations.CUTTING");
        invalid(input -> input.operations = Map.of(Pricing.Operation.DRILLING, d("2147483648")), "operations.DRILLING");
        invalid(input -> input.lamination = new CalculateOrderCommand.OrdinaryFilm(MATTE, d("124")), "lamination.thicknessMicrons");
        invalid(input -> input.lamination = new CalculateOrderCommand.OrdinaryFilm(LaminateSpecification.Surface.UNSPECIFIED, d("125")),
                "lamination.surface");
        invalid(input -> input.lamination = new CalculateOrderCommand.SpecialFilm(" ", d("28")), "lamination.materialKey");
        invalid(input -> input.basis = COMMERCIAL, "priceBasis");
        invalid(input -> {
            input.mode = PricingEngine.Mode.PRO;
            input.roll = Optional.of(d("305"));
        }, "rollWidthMm");
        var cards = cardCommand();
        cards.mode = PricingEngine.Mode.PRO;
        cards.roll = Optional.of(d("999"));
        rejectedBeforeTariff(cards, "rollWidthMm");
        cards.roll = Optional.of(d("305"));
        cards.basis = COMMERCIAL;
        rejectedBeforeTariff(cards, "priceBasis");
    }

    @Test
    void guardsDecimalPrecisionScaleAndExponentBeforeConversion() {
        for (var value : List.of(d("1e65"), d("1e-65"), d("9".repeat(65)), d("12e64"),
                new BigDecimal(BigInteger.ONE, Integer.MIN_VALUE), new BigDecimal(BigInteger.ONE, Integer.MAX_VALUE))) {
            var input = new Input();
            input.quantity = value;
            var result = rejectedBeforeTariff(input, "quantity");
            assertEquals("decimalRepresentationLimit", result.issues().get(0).parameters().get("reason"));
        }
    }

    @Test
    void missingOrCorruptTariffDataPreservesPlansAndOnlyTrustedMass() {
        var input = cardCommand();
        var fixtures = new Fixtures();
        fixtures.finishing = false;
        var noCutRate = fixtures.calculate(input);
        assertEquals(MISSING_RATE, firstIssue(noCutRate.production()).code());
        assertMass("81", CONFIRMED, mass(noCutRate).paper());
        assertMass("155.25", ESTIMATED, mass(noCutRate).total());
        assertTrue(noCutRate.selectedTotals().isEmpty());

        fixtures.finishing = true;
        fixtures.paperDensity = 0;
        var badPaper = fixtures.calculate(input);
        var issue = firstIssue(badPaper.production());
        assertEquals(INVALID_VALUE, issue.code());
        assertEquals(Map.of("rowKey", PAPER_KEY, "densityGramsPerSquareMetre", "0"), issue.parameters());
        assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass(badPaper).paper());
        assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass(badPaper).total());
        assertMass("74.25", ESTIMATED, mass(badPaper).laminate());

        var readFailure = new CalculationIssue(RATE_READ_FAILED, Optional.of("tariffs"), Map.of("priceList", "STANDARD"));
        fixtures.readFailure = Optional.of(readFailure);
        input.mode = PricingEngine.Mode.PRO;
        input.sheet = dimensions("324", "487");
        input.paper = new CalculateOrderCommand.PaperSelection(PAPER_KEY, Optional.of("cards"), Optional.of(d("300")));
        var unavailable = fixtures.calculate(input);
        assertEquals(readFailure, firstIssue(unavailable.production()));
        assertEquals(readFailure, firstIssue(unavailable.commercial().orElseThrow()));
        assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass(unavailable).paper());
        assertMass("74.25", ESTIMATED, mass(unavailable).laminate());
        assertEquals(3, fixtures.queries.size());
    }

    @ParameterizedTest
    @CsvSource({"different,300,nameMismatch", "cards,301,densityMismatch"})
    void rejectsStaleAttributesWithoutTrustingThemOrResolvingAnotherPosition(String name, String density, String attribute) {
        var input = cardCommand();
        input.paper = new CalculateOrderCommand.PaperSelection(PAPER_KEY, Optional.of(name), Optional.of(d(density)));
        var fixtures = new Fixtures();
        var order = fixtures.calculate(input);
        var issue = firstIssue(order.production());
        assertEquals(INVALID_VALUE, issue.code());
        assertEquals("true", issue.parameters().get(attribute));
        assertEquals(PAPER_KEY, issue.parameters().get("rowKey"));
        assertTrue(order.selectedTotals().isEmpty());
        assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass(order).paper());
        assertEquals(1, fixtures.queries.size());
    }

    @Test
    void missingAppliedTierDoesNotSelectOtherPriceAndUnusedDamageDoesNotBlock() {
        var fixtures = new Fixtures();
        fixtures.filmTiers = List.of(tier(10, "6"), tier(500, "-1"));
        var input = cardCommand();
        input.quantity = d("700");
        var result = fixtures.calculate(input);
        var issue = firstIssue(result.production());
        assertEquals(MISSING_RATE, issue.code());
        assertEquals("25", issue.parameters().get("tier"));
        assertTrue(result.selectedTotals().isEmpty());
        assertTrue(result.withPriceBasis(COMMERCIAL).selectedTotals().isPresent());
        assertEquals(1, fixtures.queries.size());
    }

    @Test
    void explicitlyZeroRatesAreValidAndZeroOperationDoesNotRequestATariff() {
        var fixtures = new Fixtures();
        fixtures.paperRubles = "0";
        fixtures.printRubles = "0";
        fixtures.filmTiers = List.of(tier(1, "0"));
        fixtures.finishing = false;
        var input = cardCommand();
        input.operations = Map.of(CUTTING, d("0"));
        var result = fixtures.calculate(input);
        decimal("0", result.selectedTotals().orElseThrow().totalRubles());
        decimal("0", result.withPriceBasis(COMMERCIAL).selectedTotals().orElseThrow().totalRubles());
        assertTrue(fixtures.queries.get(0).finishing().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void specialFilmUsesExactTrustedAliasOrPreservesPhysicalResultWithoutIt(boolean mapped) {
        var fixtures = new Fixtures();
        var context = CONTEXT.withPropertyValues(PREFIX + (mapped ? "special-film-tariff-names.silk-feel=" + SPECIAL_ALIAS
                : "special-film-tariff-names.holographic=Synthetic holographic alias"));
        context.run(application -> fixtures.technology = application.getBean(CalculatorTechnologySource.class).snapshot());
        var input = cardCommand();
        input.lamination = SILK;
        var order = fixtures.calculate(input);
        var plan = planned(order.production()).plan();
        assertEquals("silk-feel", plan.productionMaterial().orElseThrow().roll().materialKey());
        assertMass("81", CONFIRMED, mass(order).paper());
        assertMass("16.632", ESTIMATED, mass(order).laminate());
        assertTrue(order.rollWidthWarning().isEmpty());
        assertEquals(1, fixtures.queries.size());
        var film = fixtures.queries.get(0).film();
        if (mapped) {
            assertEquals(new TariffLookup.FilmChoice(SPECIAL_ALIAS, 28), film.orElseThrow());
            assertTrue(order.selectedTotals().isPresent());
        } else {
            assertTrue(film.isEmpty());
            assertEquals(MISSING_SETTING, firstIssue(order.production()).code());
            assertEquals(Optional.of("lamination.tariffName"), firstIssue(order.production()).field());
            assertTrue(order.selectedTotals().isEmpty());
        }
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,DATA_UNAVAILABLE,ROLL_CATALOG_UNAVAILABLE", "EMPTY,INFEASIBLE,NO_COMPATIBLE_ROLL"})
    void distinguishesUnknownAndEmptyRollCatalogs(String catalogState, ProductionPlanner.FailureKind kind,
                                                   CalculationIssue.Code code) {
        var fixtures = new Fixtures();
        CONTEXT.withPropertyValues(PREFIX + "catalog-state=" + catalogState).run(context ->
                fixtures.technology = context.getBean(CalculatorTechnologySource.class).snapshot());
        var input = cardCommand();
        input.basis = COMMERCIAL;
        var result = fixtures.calculate(input);
        var rejected = assertInstanceOf(OrderCalculator.NoPlan.class, result.production());
        assertEquals(Optional.of(kind), rejected.failureKind());
        assertTrue(rejected.issues().stream().anyMatch(issue -> issue.code() == code));
        assertInstanceOf(OrderCalculator.Priced.class, planned(result.commercial().orElseThrow()).price());
        assertTrue(result.selectedTotals().isEmpty());
    }

    @Test
    void specialFilmKeepsIndependentAliasAndReadDiagnostics() {
        var fixtures = new Fixtures();
        CONTEXT.withPropertyValues(PREFIX + "special-film-tariff-names.holographic=Synthetic holographic alias")
                .run(context -> fixtures.technology = context.getBean(CalculatorTechnologySource.class).snapshot());
        var input = cardCommand();
        input.lamination = SILK;
        var failure = new CalculationIssue(RATE_READ_FAILED, Optional.of("tariffs"), Map.of());
        fixtures.readFailure = Optional.of(failure);
        input.mode = PricingEngine.Mode.PRO;
        input.sheet = dimensions("324", "487");
        var order = fixtures.calculate(input);
        var price = assertInstanceOf(OrderCalculator.Unpriced.class, planned(order.production()).price());
        assertEquals(List.of(MISSING_SETTING, RATE_READ_FAILED), price.issues().stream().map(CalculationIssue::code).toList());
        assertEquals(failure, price.issues().get(1));
        assertInstanceOf(FinishedOrderMass.DataUnavailable.class, mass(order).paper());
        assertMass("16.632", ESTIMATED, mass(order).laminate());
        assertEquals(1, fixtures.queries.size());
    }

    @Test
    void rejectsThicknessIncompatibleWithAKnownSpecialMaterial() {
        var input = cardCommand();
        input.lamination = new CalculateOrderCommand.SpecialFilm("silk-feel", d("42"));
        rejectedBeforeTariff(input, "lamination.thicknessMicrons");
    }

    @Test
    void missingTechnologyRejectsOnlyWhenACoreRequestCannotBeBuilt() {
        var fixtures = new Fixtures();
        var input = cardCommand();
        input.lamination = new CalculateOrderCommand.SpecialFilm("unconfigured", d("28"));
        assertRejected(fixtures.service().calculate(input.command(), Optional.empty()),
                CalculateOrderResult.Reason.TECHNOLOGY_UNAVAILABLE, "lamination.widthPolicy");
        fixtures.technology = null;
        assertRejected(fixtures.service().calculate(new Input().command(), Optional.empty()),
                CalculateOrderResult.Reason.TECHNOLOGY_UNAVAILABLE, "technology");
        assertTrue(fixtures.queries.isEmpty());
    }

    @Test
    void rejectsExternalTransactionsBeforeEitherSourceIsRead() {
        var fixtures = new Fixtures();
        try {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            assertRejected(fixtures.service().calculate(new Input().command(), Optional.empty()),
                    CalculateOrderResult.Reason.ACTIVE_TRANSACTION, "transaction");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertEquals(0, fixtures.snapshots);
        assertTrue(fixtures.queries.isEmpty());
    }

    private static class Fixtures {
        CalculatorTechnologySnapshot technology = approved;
        int snapshots;
        final List<TariffLookup.Query> queries = new ArrayList<>();
        int paperDensity = 300;
        String paperRubles = "10";
        String printRubles = "4";
        List<TariffContext.Tier> filmTiers = List.of(tier(1, "6"), tier(10, "6"), tier(25, "7"), tier(50, "7"));
        boolean printing = true;
        boolean finishing = true;
        Optional<CalculationIssue> readFailure = Optional.empty();

        CalculatorTechnologySnapshot snapshot() {
            snapshots++;
            return technology;
        }

        TariffLookup lookup(TariffLookup.Query query) {
            queries.add(query);
            if (readFailure.isPresent()) {
                return new TariffLookup.Unavailable(new Pricing.DataUnavailable(List.of(readFailure.orElseThrow()),
                        Optional.empty(), Optional.empty()), Optional.empty());
            }
            var paper = new TariffCatalog.PaperRate(PAPER_KEY, "cards", paperDensity, "SRA3", rate("paper", paperRubles));
            var color = new TariffCatalog.PrintingRate("print:color", "4+0", Optional.of(TariffContext.PrintSide.COLOR),
                    Stream.of(1, 5, 10, 20, 30, 50, 100, 200, 300, 500, 1000).map(step -> tier(step, printRubles)).toList(),
                    rate("agencyPrint", printRubles));
            var films = query.film().isPresent() ? List.of(
                    new TariffCatalog.FilmRate("film:125", MATTE_NAME, 125, filmTiers),
                    new TariffCatalog.FilmRate("film:32", MATTE_NAME, 32, filmTiers),
                    new TariffCatalog.FilmRate("film:special", SPECIAL_ALIAS, 28, filmTiers)) : List.<TariffCatalog.FilmRate>of();
            var operations = finishing && !query.finishing().isEmpty()
                    ? List.of(new TariffCatalog.FinishingRate("cut", "Резка", "за изделие",
                            Optional.of(CUTTING), Optional.of(rate("cut", "1"))),
                            new TariffCatalog.FinishingRate("crease", "Биговка", "за операцию",
                                    Optional.of(Pricing.Operation.CREASING), Optional.of(rate("crease", "0.25"))))
                    : List.<TariffCatalog.FinishingRate>of();
            return new TariffCatalog(query.type(), List.of(paper), printing ? List.of(color) : List.of(), films, operations,
                    query.film().isPresent(), !query.finishing().isEmpty()).lookupForPricing(query);
        }

        CalculatorOrderService service(CalculatorAccessPolicy accessPolicy) {
            return new CalculatorOrderService(this::snapshot, this::lookup, accessPolicy);
        }

        CalculatorOrderService service() {
            return service((principal, action) -> true);
        }

        OrderCalculator.Result calculate(Input input) {
            return calculated(service().calculate(input.command(), Optional.empty()));
        }
    }

    private static class Input {
        CalculateOrderCommand.Dimensions sheet;
        CalculateOrderCommand.Dimensions product = dimensions("50", "90");
        BigDecimal quantity = d("3");
        BigDecimal interval;
        CalculateOrderCommand.PaperSelection paper = new CalculateOrderCommand.PaperSelection(PAPER_KEY,
                Optional.empty(), Optional.empty());
        Pricing.Chroma chroma = Pricing.Chroma.COLOR_ONE_SIDE;
        CalculateOrderCommand.Lamination lamination = new CalculateOrderCommand.NoLamination();
        Map<Pricing.Operation, BigDecimal> operations = Map.of();
        TariffContext.Type type = TariffContext.Type.STANDARD;
        PricingEngine.Mode mode = PricingEngine.Mode.STANDARD;
        Pricing.PriceBasis basis = PRODUCTION;
        Optional<BigDecimal> roll = Optional.empty();
        Optional<LayoutInput.Orientation> orientation = Optional.empty();
        Optional<BigDecimal> multiplier = Optional.empty();

        CalculateOrderCommand command() {
            return new CalculateOrderCommand(Optional.ofNullable(sheet), product, quantity, Optional.ofNullable(interval), paper, chroma, lamination, operations,
                    type, mode, basis, roll, orientation, multiplier);
        }
    }

    private static Input cardCommand() {
        var input = new Input();
        input.quantity = d("60");
        input.lamination = new CalculateOrderCommand.OrdinaryFilm(MATTE, d("125"));
        input.operations = Map.of(CUTTING, d("1"));
        return input;
    }

    private static void invalid(Consumer<Input> change, String field) {
        var input = new Input();
        change.accept(input);
        rejectedBeforeTariff(input, field);
    }

    private static CalculateOrderResult.Rejected rejectedBeforeTariff(Input input, String field) {
        var fixtures = new Fixtures();
        var result = assertRejected(fixtures.service().calculate(input.command(), Optional.empty()),
                CalculateOrderResult.Reason.INVALID_INPUT, field);
        assertTrue(fixtures.queries.isEmpty());
        return result;
    }

    private static CalculateOrderResult.Rejected assertRejected(CalculateOrderResult result,
                                                                 CalculateOrderResult.Reason reason, String field) {
        var rejected = assertInstanceOf(CalculateOrderResult.Rejected.class, result);
        assertEquals(reason, rejected.reason());
        assertTrue(rejected.issues().stream().anyMatch(issue -> issue.field().equals(Optional.of(field))), rejected::toString);
        return rejected;
    }

    private static CalculateOrderCommand.Dimensions dimensions(String width, String height) {
        return new CalculateOrderCommand.Dimensions(d(width), d(height));
    }

    private static OrderCalculator.Result calculated(CalculateOrderResult result) {
        return assertInstanceOf(CalculateOrderResult.Calculated.class, result).result();
    }

    private static OrderCalculator.Planned planned(OrderCalculator.Variant variant) {
        return assertInstanceOf(OrderCalculator.Planned.class, variant);
    }

    private static OrderCalculator.Priced priced(OrderCalculator.Planned variant) {
        return assertInstanceOf(OrderCalculator.Priced.class, variant.price());
    }

    private static PricingEngine.Breakdown breakdown(OrderCalculator.Variant variant) {
        return priced(planned(variant)).breakdown().orElseThrow();
    }

    private static CalculationIssue firstIssue(OrderCalculator.Variant variant) {
        return assertInstanceOf(OrderCalculator.Unpriced.class, planned(variant).price()).issues().get(0);
    }

    private static FinishedOrderMass.Calculated mass(OrderCalculator.Result result) {
        return assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
    }

    private static void assertMass(String expected, LaminateSpecification.DensityStatus status,
                                   FinishedOrderMass.Measurement measurement) {
        var mass = assertInstanceOf(FinishedOrderMass.Available.class, measurement);
        decimal(expected, mass.grams());
        assertEquals(status, mass.densityStatus());
    }

    private static TariffContext.Tier tier(int number, String rubles) {
        return new TariffContext.Tier(number, rate("tier:" + number, rubles));
    }

    private static TariffContext.Rate rate(String key, String rubles) {
        return new TariffContext.Rate(key, d(rubles));
    }

    private static BigDecimal d(String raw) {
        return new BigDecimal(raw);
    }

    private static void decimal(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), () -> "Expected " + expected + ", got " + actual);
    }
}
