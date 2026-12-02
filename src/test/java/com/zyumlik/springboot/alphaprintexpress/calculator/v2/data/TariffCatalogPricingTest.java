package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
    void exactIdDistinguishesRowsWithTheSameNameAndDensity() {
        var other = new TariffCatalog.PaperRate("paper_prices:8", "cards", 300, "SRA3",
                new TariffContext.Rate("price:8", BigDecimal.TEN));
        var catalog = catalog(TariffContext.Type.STANDARD, List.of(other, PAPER), List.of(), false);
        var byName = assertCode(catalog, query(TariffContext.Type.STANDARD, 300, Optional.empty(), Set.of()),
                CalculationIssue.Code.AMBIGUOUS_RATE);
        assertEquals("paper_prices:7,paper_prices:8", byName.get(0).parameters().get("candidateKeys"));

        var position = new TariffLookup.PaperPosition("paper_prices:8", Optional.of("cards"), OptionalInt.of(300));
        var found = assertInstanceOf(TariffLookup.Found.class, catalog.lookupForPricing(query(position)));
        assertEquals(new Pricing.Paper("paper_prices:8", 300), found.paper());
        assertEquals(found.paper(), found.context().selection().orElseThrow().paper());
        assertEquals(other.perSheet(), found.context().paperPerSheet());
        assertCode(catalog, query(new TariffLookup.PaperPosition("paper_prices:9")), CalculationIssue.Code.MISSING_RATE);
    }

    @Test
    void idDoesNotFallBackToAnotherRowWhenTheProvidedCharacteristicsDisagree() {
        var other = new TariffCatalog.PaperRate("paper_prices:8", "other cards", 301, "SRA3", ZERO);
        var catalog = catalog(TariffContext.Type.STANDARD, List.of(PAPER, other), List.of(), false);
        var wrongName = query(new TariffLookup.PaperPosition("paper_prices:7", Optional.of("other cards"),
                OptionalInt.empty()));
        var wrongDensity = query(new TariffLookup.PaperPosition("paper_prices:7", Optional.empty(),
                OptionalInt.of(301)));
        assertEquals("true", assertCode(catalog, wrongName, CalculationIssue.Code.INVALID_VALUE)
                .get(0).parameters().get("nameMismatch"));
        assertEquals("true", assertCode(catalog, wrongDensity, CalculationIssue.Code.INVALID_VALUE)
                .get(0).parameters().get("densityMismatch"));
        assertCode(catalog, query(TariffContext.Type.STANDARD, 299, Optional.empty(), Set.of()),
                CalculationIssue.Code.MISSING_RATE);
    }

    @Test
    void repeatedIdIsAmbiguousEvenIfOneOfTheRowsMatchesAdditionalChecks() {
        var duplicate = new TariffCatalog.PaperRate(PAPER.rowKey(), "Other", 301, "A3", ZERO);
        var catalog = catalog(TariffContext.Type.STANDARD, List.of(duplicate, PAPER), List.of(), false);
        var query = query(new TariffLookup.PaperPosition(PAPER.rowKey(), Optional.of("cards"), OptionalInt.of(300)));
        assertEquals("paper_prices:7,paper_prices:7", assertCode(catalog, query, CalculationIssue.Code.AMBIGUOUS_RATE)
                .get(0).parameters().get("candidateKeys"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"papers:7", "paper_prices:", "paper_prices:not-an-id", "paper_prices:7.0", "paper_prices:0",
            "paper_prices:-7", "paper_prices:+7", "paper_prices:07", "paper_prices:2147483648", "paper_prices:7 "})
    void rejectsMalformedOrUnrepresentablePositionKeys(String key) {
        assertThrows(IllegalArgumentException.class, () -> new TariffLookup.PaperPosition(key));
    }

    @Test
    void acceptsTheLargestRepresentablePositionKey() {
        assertEquals("paper_prices:2147483647", new TariffLookup.PaperPosition("paper_prices:2147483647").key());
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

    private static TariffLookup.Query query(TariffLookup.PaperPosition position) {
        return new TariffLookup.Query(TariffContext.Type.STANDARD, position, Pricing.Chroma.COLOR_ONE_SIDE,
                Optional.empty(), Set.of());
    }

    private static TariffContext.Tier tier(int step, String rate) {
        return new TariffContext.Tier(step, new TariffContext.Rate("row:" + step, new BigDecimal(rate)));
    }
}
