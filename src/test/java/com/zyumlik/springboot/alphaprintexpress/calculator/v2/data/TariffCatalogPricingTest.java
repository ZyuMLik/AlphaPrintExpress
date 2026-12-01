package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class TariffCatalogPricingTest {
    private static final String FILM = "Матовая рулонная";
    private static final TariffContext.Rate ZERO = new TariffContext.Rate("zero", BigDecimal.ZERO);
    private static final TariffCatalog.PaperRate PAPER = new TariffCatalog.PaperRate("paper_prices:7", "cards", 300,
            "SRA3", ZERO);
    private static final TariffCatalog.PrintingRate COLOR = new TariffCatalog.PrintingRate("print:color", "4+0",
            Optional.of(TariffContext.PrintSide.COLOR), List.of(tier(1, "0"), tier(5, "-2")), ZERO);
    private static final TariffCatalog.FilmRate ROLL = new TariffCatalog.FilmRate("roll", FILM, 125,
            List.of(tier(1, "0"), tier(25, "-3")));

    @Test
    void bindsExactSelectionsAndPreservesAllTiersForIndependentPlans() {
        var catalog = catalog(TariffContext.Type.STANDARD, List.of(PAPER), List.of(ROLL), true);
        var query = query(TariffContext.Type.STANDARD, 300, Optional.of(125), Set.of());
        var found = assertInstanceOf(TariffLookup.Found.class, catalog.lookupForPricing(query));
        assertEquals(new TariffContext.Selection(new Pricing.Paper("paper_prices:7", 300),
                Optional.of(new TariffContext.FilmSelection(FILM, 125))), found.context().selection().orElseThrow());
        assertEquals(COLOR.tiers(), found.context().printing().get(TariffContext.PrintSide.COLOR));
        assertEquals(ROLL.tiers(), found.context().lamination());
        assertInstanceOf(TariffLookup.Unavailable.class, catalog.lookup(query));
    }

    @Test
    void keepsThePhysicalAgencyColumnAndAllSevenAgencyLaminationTiers() {
        var seven = List.of(tier(1, "0"), tier(10, "0"), tier(25, "1"), tier(50, "2"), tier(100, "3"),
                tier(250, "4"), tier(500, "5"));
        var catalog = catalog(TariffContext.Type.AGENCY, List.of(PAPER),
                List.of(new TariffCatalog.FilmRate("agency-roll", FILM, 125, seven)), true);
        var found = assertInstanceOf(TariffLookup.Found.class,
                catalog.lookupForPricing(query(TariffContext.Type.AGENCY, 300, Optional.of(125), Set.of())));
        assertEquals(List.of(new TariffContext.Tier(1000, ZERO)), found.context().printing().get(TariffContext.PrintSide.COLOR));
        assertEquals(seven, found.context().lamination());
    }

    @Test
    void rejectsMissingExactRowsAndKeepsAmbiguousRowsOrderIndependent() {
        var exact = catalog(TariffContext.Type.STANDARD, List.of(PAPER), List.of(ROLL), true);
        assertCode(exact, query(TariffContext.Type.STANDARD, 299, Optional.of(125), Set.of()),
                CalculationIssue.Code.MISSING_RATE);
        assertCode(exact, query(TariffContext.Type.STANDARD, 300, Optional.of(124), Set.of()),
                CalculationIssue.Code.MISSING_RATE);

        var choices = new ArrayList<>(List.of(PAPER, new TariffCatalog.PaperRate("paper_prices:8", "cards",
                300, "SRA3", ZERO)));
        var query = query(TariffContext.Type.STANDARD, 300, Optional.of(125), Set.of());
        var before = assertCode(catalog(TariffContext.Type.STANDARD, choices, List.of(ROLL), true),
                query, CalculationIssue.Code.AMBIGUOUS_RATE);
        java.util.Collections.reverse(choices);
        assertEquals(before, assertCode(catalog(TariffContext.Type.STANDARD, choices, List.of(ROLL), true),
                query, CalculationIssue.Code.AMBIGUOUS_RATE));
    }

    @Test
    void ignoresUnreadOptionalSourcesUntilTheOrderRequiresThem() {
        var catalog = catalog(TariffContext.Type.STANDARD, List.of(PAPER), List.of(), false);
        assertInstanceOf(TariffLookup.Found.class,
                catalog.lookupForPricing(query(TariffContext.Type.STANDARD, 300, Optional.empty(), Set.of())));
        assertCode(catalog, query(TariffContext.Type.STANDARD, 300, Optional.of(125), Set.of()),
                CalculationIssue.Code.RATE_SOURCE_NOT_LOADED);
        assertCode(catalog, query(TariffContext.Type.STANDARD, 300, Optional.empty(), Set.of(Pricing.Operation.CUTTING)),
                CalculationIssue.Code.RATE_SOURCE_NOT_LOADED);
    }

    private static List<CalculationIssue> assertCode(TariffCatalog catalog, TariffLookup.Query query,
                                                     CalculationIssue.Code code) {
        var result = assertInstanceOf(TariffLookup.Unavailable.class, catalog.lookupForPricing(query));
        assertEquals(List.of(code), result.outcome().issues().stream().map(CalculationIssue::code).toList());
        return result.outcome().issues();
    }

    private static TariffCatalog catalog(TariffContext.Type type, List<TariffCatalog.PaperRate> paper,
                                         List<TariffCatalog.FilmRate> films, boolean loaded) {
        return new TariffCatalog(type, paper, List.of(COLOR), films, List.of(), loaded, false);
    }

    private static TariffLookup.Query query(TariffContext.Type type, int density, Optional<Integer> thickness,
                                            Set<Pricing.Operation> operations) {
        return new TariffLookup.Query(type, new TariffLookup.PaperChoice("cards", density), Pricing.Chroma.COLOR_ONE_SIDE,
                thickness.map(value -> new TariffLookup.FilmChoice(FILM, value)), operations);
    }

    private static TariffContext.Tier tier(int step, String rate) {
        return new TariffContext.Tier(step, new TariffContext.Rate("row:" + step, new BigDecimal(rate)));
    }
}
