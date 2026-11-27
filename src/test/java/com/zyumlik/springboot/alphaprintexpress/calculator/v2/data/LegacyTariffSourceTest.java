package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperPricesRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PostPrintingProcessingRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationAgencyRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfPrintingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.COLOR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.MONOCHROME;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.AGENCY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.STANDARD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LegacyTariffSourceTest {
    private final PaperPricesRepository paper = mock(PaperPricesRepository.class);
    private final PriceOfPrintingRepository printing = mock(PriceOfPrintingRepository.class);
    private final PriceOfLaminationRepository standardFilm = mock(PriceOfLaminationRepository.class);
    private final PriceOfLaminationAgencyRepository agencyFilm = mock(PriceOfLaminationAgencyRepository.class);
    private final PostPrintingProcessingRepository finishing = mock(PostPrintingProcessingRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final SimpleTransactionStatus transaction = new SimpleTransactionStatus();
    private final LegacyTariffSource source =
            new LegacyTariffSource(paper, printing, standardFilm, agencyFilm, finishing, transactions);

    @BeforeEach
    void stubSharedSources() {
        when(transactions.getTransaction(any())).thenReturn(transaction);
        when(paper.findAll()).thenReturn(List.of(paper(7, 250, "A4"), paper(8, 300, "SRA3")));
        when(printing.findAll()).thenReturn(List.of(printing(21, "1+0", 10), printing(20, " 4 + 0 ", 0)));
    }

    @Test
    void standardReadsAllTiersBySideAndRetainsPaperAndFilmMetadata() {
        var sheet = paper(8, 300, "SRA3");
        when(paper.findAll()).thenReturn(List.of(paper(7, 250, "A4"), sheet));
        when(standardFilm.findAll()).thenReturn(List.of(standardFilm(31, 80), standardFilm(32, 125)));
        when(finishing.findAll()).thenReturn(List.of(finishing(40, "Биговка", "за операцию", 0.13)));

        var found = assertInstanceOf(TariffLookup.Found.class, source.lookup(query(STANDARD, 300, 125,
                Set.of(Pricing.Operation.CREASING))));
        var context = found.context();
        assertEquals(STANDARD, context.type());
        assertEquals(new Pricing.Paper("paper_prices:8", 300), found.paper());
        assertEquals("paper_prices:8:price", context.paperPerSheet().key());
        assertEquals(BigDecimal.ZERO, context.paperPerSheet().rubles());
        assertEquals(List.of(250, 300), found.catalog().paper().stream()
                .map(row -> row.densityGramsPerSquareMetre()).toList());
        sheet.setFormat("changed after reading");
        assertEquals("SRA3", found.catalog().paper().get(1).formatLabel());
        assertTiers(context.printing().get(COLOR), List.of(1, 5, 10, 20, 30, 50, 100, 200, 300, 500, 1000), 0);
        assertTiers(context.printing().get(MONOCHROME), List.of(1, 5, 10, 20, 30, 50, 100, 200, 300, 500, 1000), 10);
        assertTiers(context.lamination(), List.of(1, 10, 25, 50, 100, 250, 500), 0);
        assertEquals("price_of_lamination:32:1", context.lamination().get(0).perSheet().key());
        assertEquals(List.of(80, 125), found.catalog().lamination().stream().map(row -> row.thicknessMicrons()).toList());
        assertEquals(new BigDecimal("0.13"), context.finishing().get(Pricing.Operation.CREASING).rubles());
        assertEquals("за операцию", found.catalog().finishing().get(0).serviceType());
        verifyNoInteractions(agencyFilm);

        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, definition.getValue().getIsolationLevel());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, definition.getValue().getPropagationBehavior());
        verify(transactions).commit(transaction);
    }

    @Test
    void agencyUsesItsOwnPaperAndFilmAndExposesThePrinting1000ColumnAsAFlatRate() {
        when(agencyFilm.findAll()).thenReturn(List.of(agencyFilm(32, 125)));
        when(finishing.findAll()).thenReturn(List.of(finishing(41, "Резка", "за изделие", 0)));

        var found = assertInstanceOf(TariffLookup.Found.class, source.lookup(query(AGENCY, 300, 125,
                Set.of(Pricing.Operation.CUTTING))));
        var context = found.context();
        assertEquals(AGENCY, context.type());
        assertEquals(BigDecimal.valueOf(19), context.paperPerSheet().rubles());
        assertEquals("paper_prices:8:price_agency", context.paperPerSheet().key());
        assertEquals(List.of(new TariffContext.Tier(1,
                new TariffContext.Rate("price_of_printing:20:1000", BigDecimal.valueOf(10)))), context.printing().get(COLOR));
        assertEquals(List.of(new TariffContext.Tier(1,
                new TariffContext.Rate("price_of_printing:21:1000", BigDecimal.valueOf(20)))), context.printing().get(MONOCHROME));
        assertEquals(11, found.catalog().printing().get(0).tiers().size());
        assertTiers(context.lamination(), List.of(1, 10, 25, 50, 100, 250, 500), 21);
        assertEquals("price_of_lamination_agency:32:1", context.lamination().get(0).perSheet().key());
        assertEquals(0, context.finishing().get(Pricing.Operation.CUTTING).rubles().signum());
        verifyNoInteractions(standardFilm);
    }

    @ParameterizedTest
    @CsvSource({
            "Резка,CUTTING",
            "Скругление углов,ROUND_CORNERS",
            "Вырубка отверстия на бейдж,BADGE_HOLE",
            "Биговка,CREASING",
            "Фальцовка,FOLDING",
            "Перфорация,PERFORATION",
            "Сверление,DRILLING"
    })
    void mapsEachSupportedFinishingOperation(String name, Pricing.Operation operation) {
        when(finishing.findAll()).thenReturn(List.of(finishing(40, name, "test-unit", 2.15)));
        var found = assertInstanceOf(TariffLookup.Found.class,
                source.lookup(query(STANDARD, 300, null, Set.of(operation))));
        assertEquals(Map.of(operation, new TariffContext.Rate("post_printing_processing:40", new BigDecimal("2.15"))),
                found.context().finishing());
    }

    @Test
    void skipsUnrequestedFilmAndFinishingAndOnlyRequiresThePrintedSides() {
        when(printing.findAll()).thenReturn(List.of(printing(20, "4+0", 0), printing(99, "4+4", 10)));
        var query = new TariffLookup.Query(STANDARD, new TariffLookup.PaperChoice("Paper", 300),
                Pricing.Chroma.COLOR_BOTH_SIDES, Optional.empty(), Set.of());
        var found = assertInstanceOf(TariffLookup.Found.class, source.lookup(query));
        assertEquals(Set.of(COLOR), found.context().printing().keySet());
        assertTrue(found.catalog().printing().get(1).side().isEmpty());
        assertTrue(found.context().lamination().isEmpty());
        assertTrue(found.context().finishing().isEmpty());
        verifyNoInteractions(standardFilm, agencyFilm, finishing);
    }

    @Test
    void missingRequiredRowsProduceDataUnavailableAndRetainNearbyCandidates() {
        when(printing.findAll()).thenReturn(List.of(printing(20, "4+0", 0)));
        when(standardFilm.findAll()).thenReturn(List.of(standardFilm(31, 80)));
        when(finishing.findAll()).thenReturn(List.of(finishing(42, "Сборка", "за изделие", 2)));

        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class, source.lookup(
                query(STANDARD, 290, 125, Set.of(Pricing.Operation.CUTTING))));
        var issues = byField(unavailable);
        assertEquals(Set.of("paper", "chroma", "lamination", "operations.CUTTING"), issues.keySet());
        assertTrue(issues.values().stream().allMatch(issue -> issue.code() == CalculationIssue.Code.MISSING_RATE));
        assertEquals("MONOCHROME", issues.get("chroma").parameters().get("requested"));
        var catalog = unavailable.catalog().orElseThrow();
        assertEquals(2, catalog.paper().size());
        assertEquals(80, catalog.lamination().get(0).thicknessMicrons());
        assertEquals("Сборка", catalog.finishing().get(0).name());
    }

    @Test
    void duplicateExactMatchesKeepEveryCandidateAndNeverResolveToTheFirstRow() {
        when(paper.findAll()).thenReturn(List.of(paper(9, 300, "A4"), paper(8, 300, "SRA3")));
        when(printing.findAll()).thenReturn(List.of(printing(22, "4 + 0", 0), printing(20, "4+0", 5),
                printing(21, "1+0", 10)));
        when(standardFilm.findAll()).thenReturn(List.of(standardFilm(33, 125), standardFilm(32, 125)));
        when(finishing.findAll()).thenReturn(List.of(finishing(41, "Резка", "unit-A", 0),
                finishing(40, "Резка", "unit-B", 2)));

        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class, source.lookup(
                query(STANDARD, 300, 125, Set.of(Pricing.Operation.CUTTING))));
        var issues = byField(unavailable);
        assertEquals(4, issues.size());
        assertTrue(issues.values().stream().allMatch(issue -> issue.code() == CalculationIssue.Code.AMBIGUOUS_RATE));
        assertEquals("paper_prices:8,paper_prices:9", issues.get("paper").parameters().get("candidateKeys"));
        assertEquals("price_of_printing:20,price_of_printing:22", issues.get("chroma").parameters().get("candidateKeys"));
        assertEquals("price_of_lamination:32,price_of_lamination:33", issues.get("lamination").parameters().get("candidateKeys"));
        assertEquals("post_printing_processing:40,post_printing_processing:41",
                issues.get("operations.CUTTING").parameters().get("candidateKeys"));
        assertEquals(List.of("A4", "SRA3"),
                unavailable.catalog().orElseThrow().paper().stream().map(row -> row.formatLabel()).toList());
    }

    @Test
    void aNonFiniteRequiredRateIsUnavailableRatherThanConvertedToZero() {
        when(finishing.findAll()).thenReturn(List.of(finishing(41, "Резка", "test-unit", Double.NaN)));
        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class,
                source.lookup(query(STANDARD, 300, null, Set.of(Pricing.Operation.CUTTING))));
        assertEquals(CalculationIssue.Code.INVALID_RATE, byField(unavailable).get("operations.CUTTING").code());
        assertTrue(unavailable.catalog().orElseThrow().finishing().get(0).rate().isEmpty());
    }

    @Test
    void negativePaperRateIdentifiesSelectedRowAndPriceColumn() {
        var selected = paper(8, 300, "SRA3");
        selected.setPriceAgency(-1);
        when(paper.findAll()).thenReturn(List.of(selected));

        assertInvalidRate(source.lookup(query(AGENCY, 300, null, Set.of())),
                "paper", "paper_prices:8", "paper_prices:8:price_agency");
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,4+0,20,100", "STANDARD,1+0,21,100", "AGENCY,4+0,20,1000", "AGENCY,1+0,21,1000"})
    void negativePrintingRateIdentifiesTheSourceTier(TariffContext.Type type, String chroma, int rowId, int tier) {
        var color = printing(20, "4+0", 0);
        var mono = printing(21, "1+0", 10);
        var affected = chroma.equals("4+0") ? color : mono;
        if (tier == 1000) {
            affected.setCirculationUpTo1000(-1);
        } else {
            affected.setCirculationUpTo100(-1);
        }
        when(printing.findAll()).thenReturn(List.of(mono, color));

        String rowKey = "price_of_printing:" + rowId;
        assertInvalidRate(source.lookup(query(type, 300, null, Set.of())), "chroma", rowKey, rowKey + ":" + tier);
    }

    @Test
    void negativeLaminationRateIdentifiesTheSourceTier() {
        var film = standardFilm(32, 125);
        film.setCirculationUpTo25(-1);
        when(standardFilm.findAll()).thenReturn(List.of(film));

        assertInvalidRate(source.lookup(query(STANDARD, 300, 125, Set.of())),
                "lamination", "price_of_lamination:32", "price_of_lamination:32:25");
    }

    @Test
    void negativeFinishingRateIdentifiesTheSourceRow() {
        when(finishing.findAll()).thenReturn(List.of(finishing(41, "Резка", "unit", -1)));

        assertInvalidRate(source.lookup(query(STANDARD, 300, null, Set.of(Pricing.Operation.CUTTING))),
                "operations.CUTTING", "post_printing_processing:41", "post_printing_processing:41");
    }

    @Test
    void ignoresNegativeRatesOutsideTheContextAndPreservesConfirmedZeroes() {
        var selected = paper(8, 300, "SRA3");
        selected.setPrice(-1);
        selected.setPriceAgency(0);
        var otherPaper = paper(7, 250, "A4");
        otherPaper.setPriceAgency(-1);
        when(paper.findAll()).thenReturn(List.of(otherPaper, selected));
        var color = printing(20, "4+0", -1);
        color.setCirculationUpTo1000(0);
        when(printing.findAll()).thenReturn(List.of(color, printing(21, "1+0", -20)));
        var film = agencyFilm(32, 125);
        film.setCirculationUpTo1(0);
        var otherFilm = agencyFilm(33, 80);
        otherFilm.setCirculationUpTo1(-1);
        when(agencyFilm.findAll()).thenReturn(List.of(otherFilm, film));
        when(finishing.findAll()).thenReturn(List.of(
                finishing(41, "Резка", "unit", 0), finishing(42, "Биговка", "unit", -1)));
        var query = new TariffLookup.Query(AGENCY, new TariffLookup.PaperChoice("Paper", 300),
                Pricing.Chroma.COLOR_ONE_SIDE, Optional.of(new TariffLookup.FilmChoice("Film", 125)),
                Set.of(Pricing.Operation.CUTTING));

        var context = assertInstanceOf(TariffLookup.Found.class, source.lookup(query)).context();
        assertEquals(0, context.paperPerSheet().rubles().signum());
        assertEquals(0, context.printing().get(COLOR).get(0).perSheet().rubles().signum());
        assertEquals(0, context.lamination().get(0).perSheet().rubles().signum());
        assertEquals(0, context.finishing().get(Pricing.Operation.CUTTING).rubles().signum());
    }

    @Test
    void repeatedLaminationLookupDistinguishesUnreadFromReadAndEmpty() {
        var initial = assertInstanceOf(TariffLookup.Found.class,
                source.lookup(query(STANDARD, 300, null, Set.of())));
        var withFilm = query(STANDARD, 300, 125, Set.of());
        var unread = assertInstanceOf(TariffLookup.Unavailable.class, initial.catalog().lookup(withFilm));
        assertEquals(CalculationIssue.Code.RATE_SOURCE_NOT_LOADED, byField(unread).get("lamination").code());
        verifyNoInteractions(standardFilm, agencyFilm);

        when(standardFilm.findAll()).thenReturn(List.of());
        var empty = assertInstanceOf(TariffLookup.Unavailable.class, source.lookup(withFilm));
        assertTrue(empty.catalog().orElseThrow().laminationLoaded());
        assertEquals(CalculationIssue.Code.MISSING_RATE, byField(empty).get("lamination").code());
    }

    @Test
    void repeatedFinishingLookupDistinguishesUnreadFromReadAndEmpty() {
        var initial = assertInstanceOf(TariffLookup.Found.class,
                source.lookup(query(STANDARD, 300, null, Set.of())));
        var withFinishing = query(STANDARD, 300, null, Set.of(Pricing.Operation.CUTTING));
        var unread = assertInstanceOf(TariffLookup.Unavailable.class, initial.catalog().lookup(withFinishing));
        assertEquals(CalculationIssue.Code.RATE_SOURCE_NOT_LOADED, byField(unread).get("operations").code());
        verifyNoInteractions(finishing);

        when(finishing.findAll()).thenReturn(List.of());
        var empty = assertInstanceOf(TariffLookup.Unavailable.class, source.lookup(withFinishing));
        assertTrue(empty.catalog().orElseThrow().finishingLoaded());
        assertEquals(CalculationIssue.Code.MISSING_RATE, byField(empty).get("operations.CUTTING").code());
    }

    @Test
    void failedCommitDoesNotPublishTheCatalogReadInTheTransaction() {
        doThrow(new TransactionSystemException("synthetic commit failure")).when(transactions).commit(transaction);

        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class,
                source.lookup(query(STANDARD, 300, null, Set.of())));
        assertEquals(CalculationIssue.Code.RATE_READ_FAILED, byField(unavailable).get("tariffs").code());
        assertTrue(unavailable.catalog().isEmpty());
        verify(paper).findAll();
        verify(printing).findAll();
        verify(transactions).commit(transaction);
        verifyNoInteractions(standardFilm, agencyFilm, finishing);
    }

    private static void assertInvalidRate(TariffLookup result, String field, String rowKey, String rateKey) {
        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class, result);
        var issue = byField(unavailable).get(field);
        assertEquals(CalculationIssue.Code.INVALID_RATE, issue.code());
        assertEquals(rowKey, issue.parameters().get("rowKey"));
        assertEquals(rateKey, issue.parameters().get("rateKey"));
        assertTrue(new BigDecimal(issue.parameters().get("rubles")).signum() < 0);
    }

    @Test
    void sourceReadFailureRollsBackAndReturnsDataUnavailableWithoutAPartialCatalog() {
        when(agencyFilm.findAll()).thenThrow(new DataAccessResourceFailureException("synthetic database failure"));
        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class,
                source.lookup(query(AGENCY, 300, 125, Set.of())));
        assertEquals(CalculationIssue.Code.RATE_READ_FAILED, byField(unavailable).get("tariffs").code());
        assertEquals(Map.of("priceList", "AGENCY"), byField(unavailable).get("tariffs").parameters());
        assertFalse(unavailable.catalog().isPresent());
        verify(transactions).rollback(transaction);
        verifyNoInteractions(standardFilm);
    }

    @Test
    void failureToStartTheSnapshotAlsoReturnsDataUnavailable() {
        when(transactions.getTransaction(any())).thenThrow(new CannotCreateTransactionException("synthetic failure"));
        var unavailable = assertInstanceOf(TariffLookup.Unavailable.class,
                source.lookup(query(STANDARD, 300, null, Set.of())));
        assertEquals(CalculationIssue.Code.RATE_READ_FAILED, byField(unavailable).get("tariffs").code());
        verifyNoInteractions(paper, printing, standardFilm, agencyFilm, finishing);
    }

    private static Map<String, CalculationIssue> byField(TariffLookup.Unavailable result) {
        return result.outcome().issues().stream()
                .collect(Collectors.toMap(issue -> issue.field().orElseThrow(), issue -> issue));
    }

    private static TariffLookup.Query query(
            TariffContext.Type type, int density, Integer thickness, Set<Pricing.Operation> operations) {
        var film = Optional.ofNullable(thickness).map(value -> new TariffLookup.FilmChoice("Film", value));
        return new TariffLookup.Query(type, new TariffLookup.PaperChoice("Paper", density),
                Pricing.Chroma.COLOR_AND_MONO, film, operations);
    }

    private static void assertTiers(List<TariffContext.Tier> tiers, List<Integer> expectedThresholds, int firstPrice) {
        assertEquals(expectedThresholds, tiers.stream().map(TariffContext.Tier::minimumSheets).toList());
        for (int index = 0; index < tiers.size(); index++) {
            assertEquals(BigDecimal.valueOf(firstPrice + index), tiers.get(index).perSheet().rubles());
        }
    }

    private static PaperPrices paper(int id, int density, String format) {
        var row = new PaperPrices();
        row.setId(id);
        row.setName("Paper");
        row.setDensity(density);
        row.setFormat(format);
        row.setPrice(0);
        row.setPriceAgency(19);
        return row;
    }

    private static PriceOfPrinting printing(int id, String chroma, int firstPrice) {
        var row = new PriceOfPrinting();
        row.setId(id);
        row.setChroma(chroma);
        row.setCirculationUpTo1(firstPrice);
        row.setCirculationUpTo5(firstPrice + 1);
        row.setCirculationUpTo10(firstPrice + 2);
        row.setCirculationUpTo20(firstPrice + 3);
        row.setCirculationUpTo30(firstPrice + 4);
        row.setCirculationUpTo50(firstPrice + 5);
        row.setCirculationUpTo100(firstPrice + 6);
        row.setCirculationUpTo200(firstPrice + 7);
        row.setCirculationUpTo300(firstPrice + 8);
        row.setCirculationUpTo500(firstPrice + 9);
        row.setCirculationUpTo1000(firstPrice + 10);
        return row;
    }

    private static PriceOfLamination standardFilm(int id, int thickness) {
        var row = new PriceOfLamination();
        row.setId(id);
        row.setName("Film");
        row.setMicrons(thickness);
        row.setCirculationUpTo1(0);
        row.setCirculationUpTo10(1);
        row.setCirculationUpTo25(2);
        row.setCirculationUpTo50(3);
        row.setCirculationUpTo100(4);
        row.setCirculationUpTo250(5);
        row.setCirculationUpTo500(6);
        return row;
    }

    private static PriceOfLaminationAgency agencyFilm(int id, int thickness) {
        var row = new PriceOfLaminationAgency();
        row.setId(id);
        row.setName("Film");
        row.setMicrons(thickness);
        row.setCirculationUpTo1(21);
        row.setCirculationUpTo10(22);
        row.setCirculationUpTo25(23);
        row.setCirculationUpTo50(24);
        row.setCirculationUpTo100(25);
        row.setCirculationUpTo250(26);
        row.setCirculationUpTo500(27);
        return row;
    }

    private static PostPrintingProcessing finishing(int id, String name, String serviceType, double price) {
        var row = new PostPrintingProcessing();
        row.setId(id);
        row.setName(name);
        row.setServiceType(serviceType);
        row.setPrice(price);
        return row;
    }
}
