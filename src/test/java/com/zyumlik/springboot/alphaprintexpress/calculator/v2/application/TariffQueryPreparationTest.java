package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CompatibilityProfile;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.RollLaminationEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.STANDARD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TariffQueryPreparationTest {
    private static final String PAPER_KEY = "paper_prices:8";
    private static final String SPECIAL_TARIFF_NAME = "synthetic catalog alias";
    private static final Pricing.Chroma CHROMA = Pricing.Chroma.COLOR_ONE_SIDE;
    private static final PricingEngine.Settings AUTO = settings(Map.of());

    @ParameterizedTest
    @CsvSource({"MATTE,Матовая рулонная", "GLOSSY,Глянцевая рулонная"})
    void ordinaryFilmUsesTheSameExactNameAndThicknessInQueryAndPricing(LaminateSpecification.Surface surface,
                                                                    String tariffName) {
        var film = new OrderCalculator.Film(surface, 125);
        var lamination = lamination(film);
        var query = assertInstanceOf(TariffLookup.Query.class, prepare(lamination, AUTO));
        assertEquals(new TariffLookup.FilmChoice(tariffName, 125), query.film().orElseThrow());

        var noExactThickness = assertInstanceOf(TariffLookup.Unavailable.class,
                catalog(tariffName, 124).lookupForPricing(query));
        assertEquals(CalculationIssue.Code.MISSING_RATE, noExactThickness.outcome().issues().get(0).code());
        assertEquals(Optional.of("lamination"), noExactThickness.outcome().issues().get(0).field());

        var resolved = assertInstanceOf(TariffLookup.Found.class, catalog(tariffName, 125).lookupForPricing(query));
        assertEquals(AUTO.resolveFilmTariff(film), resolved.context().selection().orElseThrow().film());
        var result = calculate(lamination, AUTO, new OrderCalculator.AvailableTariffs(resolved.context(), Optional.of(film)));
        assertTrue(result.selectedTotals().isPresent());
        assertTrue(result.withPriceBasis(Pricing.PriceBasis.COMMERCIAL).selectedTotals().isPresent());
    }

    @Test
    void specialFilmUsesOnlyTheConfiguredCatalogAlias() {
        var film = specialFilm();
        var lamination = lamination(film);
        var settings = settings(Map.of(film, SPECIAL_TARIFF_NAME));
        var query = assertInstanceOf(TariffLookup.Query.class, prepare(lamination, settings));
        assertEquals(new TariffLookup.FilmChoice(SPECIAL_TARIFF_NAME, 95), query.film().orElseThrow());
        var found = assertInstanceOf(TariffLookup.Found.class,
                catalog(SPECIAL_TARIFF_NAME, 95).lookupForPricing(query));
        var snapshot = new OrderCalculator.AvailableTariffs(found.context(), Optional.of(film));
        assertEquals(settings.resolveFilmTariff(film), found.context().selection().orElseThrow().film());
        assertTrue(calculate(lamination, settings, snapshot).selectedTotals().isPresent());

        var mismatched = settings(Map.of(film, "incompatible synthetic alias"));
        var result = calculate(lamination, mismatched, snapshot);
        var issue = pricingIssue(result);
        assertEquals(CalculationIssue.Code.MISSING_RATE, issue.code());
        assertEquals("incompatible synthetic alias", issue.parameters().get("requested"));
        assertTrue(result.selectedTotals().isEmpty());
    }

    @Test
    void missingSpecialAliasPreservesThePlanAndMassAndDoesNotMeanNoLamination() {
        var film = specialFilm();
        var lamination = lamination(film);
        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class, prepare(lamination, AUTO));
        assertTrue(unavailable.catalog().isEmpty());
        var issue = unavailable.outcome().issues().get(0);
        assertEquals(CalculationIssue.Code.MISSING_SETTING, issue.code());
        assertEquals(Optional.of("lamination.tariffName"), issue.field());
        assertEquals(unavailable, prepare(lamination, settings(Map.of(film, " "))));

        var result = calculate(lamination, AUTO, new OrderCalculator.UnavailableTariffs(List.of(issue)));
        assertEquals(issue, pricingIssue(result));
        assertTrue(result.selectedTotals().isEmpty());
        var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
        var total = assertInstanceOf(FinishedOrderMass.Available.class, mass.total());
        assertEquals(0, new BigDecimal("100.17").compareTo(total.grams()));

        var trusted = settings(Map.of(film, SPECIAL_TARIFF_NAME));
        var query = assertInstanceOf(TariffLookup.Query.class, prepare(lamination, trusted));
        var found = assertInstanceOf(TariffLookup.Found.class,
                catalog(SPECIAL_TARIFF_NAME, 95).lookupForPricing(query));
        // Even a ready snapshot cannot bypass the pricing engine's check of the trusted mapping.
        var engineCheck = calculate(lamination, AUTO, new OrderCalculator.AvailableTariffs(found.context(), Optional.of(film)));
        assertEquals(issue, pricingIssue(engineCheck));
        assertEquals(mass, engineCheck.mass());
    }

    @Test
    void anUnlaminatedOrderDoesNotRequireAFilmTariffName() {
        var query = assertInstanceOf(TariffLookup.Query.class, prepare(new OrderCalculator.NoLamination(), AUTO));
        assertTrue(query.film().isEmpty());
    }

    private static TariffLookup.PreparedQuery prepare(OrderCalculator.Lamination lamination, PricingEngine.Settings settings) {
        return TariffLookup.Query.forPricing(STANDARD, new TariffLookup.PaperPosition(PAPER_KEY), CHROMA, lamination,
                Set.of(), settings);
    }

    private static PricingEngine.Settings settings(Map<OrderCalculator.Film, String> aliases) {
        return new PricingEngine.Settings(PricingEngine.Mode.STANDARD, PricingEngine.LongSheetProfile.DEFAULT,
                Optional.empty(), aliases);
    }

    private static OrderCalculator.Film specialFilm() {
        return new OrderCalculator.Film(LaminateSpecification.Surface.MATTE, 95, Optional.of("synthetic-material"));
    }

    private static OrderCalculator.RollLamination lamination(OrderCalculator.Film film) {
        if (film.specialMaterialKey().isPresent()) {
            return new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty(),
                    new OrderCalculator.RollWidths(BigDecimal.valueOf(330), BigDecimal.valueOf(305)));
        }
        return new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
    }

    private static TariffCatalog catalog(String tariffName, int thickness) {
        var rate = new TariffContext.Rate("synthetic-rate", BigDecimal.ONE);
        var tiers = List.of(new TariffContext.Tier(1, rate));
        var paper = new TariffCatalog.PaperRate(PAPER_KEY, "synthetic-paper", 300, "SRA3", rate);
        var print = new TariffCatalog.PrintingRate("print", "4+0", Optional.of(TariffContext.PrintSide.COLOR), tiers, rate);
        var film = new TariffCatalog.FilmRate("film", tariffName, thickness, tiers);
        return new TariffCatalog(STANDARD, List.of(paper), List.of(print), List.of(film), List.of(), true, false);
    }

    private static OrderCalculator.Result calculate(OrderCalculator.RollLamination lamination, PricingEngine.Settings settings,
                                                    OrderCalculator.TariffSnapshot snapshot) {
        var film = lamination.film();
        var roll = new RollLaminationEngine.Roll(film.specialMaterialKey().orElse("ordinary"),
                lamination.widths().productionMm(), film.thicknessMicrons());
        var density = new LaminateSpecification.ArealDensity(new BigDecimal("35.5"), "synthetic",
                LaminateSpecification.DensityStatus.CONFIRMED);
        var material = new LaminateSpecification(roll, Optional.empty(), Optional.empty(), "synthetic",
                BigDecimal.TEN, film.surface(), Optional.of(density));
        var specialWidths = film.specialMaterialKey().isPresent() ? Map.of(film, lamination.widths())
                : Map.<OrderCalculator.Film, OrderCalculator.RollWidths>of();
        var technology = new ProductionPlanner.Technology(Optional.of(List.of(AS_GIVEN)),
                Optional.of(List.of(new ProductionPlanner.AvailableRoll(material, 0))), specialWidths);
        var zero = BigDecimal.ZERO;
        var edge = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        var layout = new LayoutInput(new LayoutInput.SheetSize(BigDecimal.valueOf(324), BigDecimal.valueOf(487)),
                new LayoutInput.ProductSize(BigDecimal.valueOf(50), BigDecimal.valueOf(90)),
                new LayoutInput.Settings(edge, edge, edge, new BigDecimal("2.5"), Set.of(AS_GIVEN),
                        Set.of(AS_GIVEN, ROTATED_90)));
        var paperDensity = new FinishedOrderMass.PaperDensity(BigDecimal.valueOf(300),
                LaminateSpecification.DensityStatus.CONFIRMED);
        var request = new OrderCalculator.Request(layout, 60, PAPER_KEY, Optional.of(paperDensity), CHROMA, lamination,
                Map.of(), snapshot, Optional.empty(), Pricing.PriceBasis.PRODUCTION);
        return OrderCalculator.forContext(technology, CompatibilityProfile.CALCULATOR_1_0, settings).calculate(request);
    }

    private static CalculationIssue pricingIssue(OrderCalculator.Result result) {
        var plan = assertInstanceOf(OrderCalculator.Planned.class, result.production());
        assertTrue(plan.plan().productionMaterial().isPresent());
        var unavailable = assertInstanceOf(OrderCalculator.Unpriced.class, plan.price());
        assertEquals(Optional.of(PricingEngine.Failure.DATA_UNAVAILABLE), unavailable.failureKind());
        assertEquals(1, unavailable.issues().size());
        return unavailable.issues().get(0);
    }
}
