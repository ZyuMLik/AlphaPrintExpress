package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderCommand;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorOrderService;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.config.CalculatorTechnologyConfiguration;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffSource;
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
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.COLOR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.MONOCHROME;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.AGENCY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.STANDARD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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

    @ParameterizedTest
    @CsvSource({"STANDARD", "AGENCY"})
    void paperOnlyQueryNeverReadsPrintingAndRecordsTheCatalogScope(TariffContext.Type type) {
        when(printing.findAll()).thenThrow(new DataAccessResourceFailureException("unused source"));
        var selection = new TariffLookup.PaperPosition("paper_prices:8", Optional.of("Paper"),
                OptionalInt.of(300));
        var query = new TariffLookup.Query(type, selection, Pricing.Chroma.NO_PRINTING, Optional.empty(), Set.of());
        var result = assertInstanceOf(TariffLookup.Found.class, source.lookupForPricing(query));
        assertEquals(new Pricing.Paper("paper_prices:8", 300), result.paper());
        assertTrue(result.context().printing().isEmpty());
        assertFalse(result.catalog().printingLoaded());
        var printingQuery = new TariffLookup.Query(type, selection, Pricing.Chroma.COLOR_ONE_SIDE, Optional.empty(), Set.of());
        var unread = assertInstanceOf(TariffLookup.Unavailable.class, result.catalog().lookupForPricing(printingQuery));
        assertEquals(CalculationIssue.Code.RATE_SOURCE_NOT_LOADED, byField(unread).get("chroma").code());

        var emptyPrinting = new TariffCatalog(type, result.catalog().paper(), List.of(), List.of(), List.of(), false, false);
        var missing = assertInstanceOf(TariffLookup.Unavailable.class, emptyPrinting.lookupForPricing(printingQuery));
        assertEquals(CalculationIssue.Code.MISSING_RATE, byField(missing).get("chroma").code());
        verify(paper).findAll();
        verify(transactions).commit(transaction);
        verifyNoInteractions(printing, standardFilm, agencyFilm, finishing);
    }

    @ParameterizedTest
    @CsvSource({"STANDARD", "AGENCY"})
    void unprintedLaminatedOrderReadsOnlyTheRequestedFilmListAndFinishing(TariffContext.Type type) {
        if (type == STANDARD) {
            when(standardFilm.findAll()).thenReturn(List.of(standardFilm(32, 125)));
        } else {
            when(agencyFilm.findAll()).thenReturn(List.of(agencyFilm(32, 125)));
        }
        when(finishing.findAll()).thenReturn(List.of(finishing(41, "Резка", "за изделие", 1)));
        var query = new TariffLookup.Query(type, new TariffLookup.PaperPosition("paper_prices:8"),
                Pricing.Chroma.NO_PRINTING, Optional.of(new TariffLookup.FilmChoice("Film", 125)),
                Set.of(Pricing.Operation.CUTTING));
        var result = assertInstanceOf(TariffLookup.Found.class, source.lookupForPricing(query));
        assertEquals(7, result.context().lamination().size());
        assertEquals(Set.of(Pricing.Operation.CUTTING), result.context().finishing().keySet());
        assertTrue(result.context().printing().isEmpty());
        if (type == STANDARD) {
            verify(standardFilm).findAll();
            verifyNoInteractions(agencyFilm);
        } else {
            verify(agencyFilm).findAll();
            verifyNoInteractions(standardFilm);
        }
        verify(paper).findAll();
        verify(finishing).findAll();
        verifyNoInteractions(printing);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void unprintedOrderPreservesFailuresOfNecessaryReadOrCommit(boolean failCommit) {
        var query = new TariffLookup.Query(STANDARD, new TariffLookup.PaperPosition("paper_prices:8"),
                Pricing.Chroma.NO_PRINTING, Optional.empty(), Set.of());
        if (failCommit) {
            doThrow(new TransactionSystemException("synthetic commit failure")).when(transactions).commit(transaction);
        } else {
            when(paper.findAll()).thenThrow(new DataAccessResourceFailureException("synthetic paper failure"));
        }
        var result = assertInstanceOf(TariffLookup.Unavailable.class, source.lookupForPricing(query));
        assertEquals(CalculationIssue.Code.RATE_READ_FAILED, byField(result).get("tariffs").code());
        assertTrue(result.catalog().isEmpty());
        assertTrue(result.paper().isEmpty());
        verify(paper).findAll();
        verifyNoInteractions(printing, standardFilm, agencyFilm, finishing);
    }

    @Test
    void applicationUsesOnlyTheDetachedSnapshotAfterCommit() {
        var row = paper(8, 300, "SRA3");
        row.setPrice(2);
        when(paper.findAll()).thenReturn(List.of(row));
        when(transactions.getTransaction(any())).thenAnswer(invocation -> {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            return transaction;
        });
        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            row.setPrice(-1);
            row.setDensity(0);
            TransactionSynchronizationManager.setActualTransactionActive(false);
            return null;
        }).when(transactions).commit(transaction);

        try {
            var result = calculateThroughApplication();
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(300, result.request().paperDensity().orElseThrow().gramsPerSquareMetre().intValueExact());
            assertEquals(0, new BigDecimal("2.10").compareTo(result.selectedTotals().orElseThrow().totalRubles()));
            verify(transactions).commit(transaction);
            verify(paper).findAll();
            verify(printing).findAll();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void applicationPreservesGeometryButDiscardsPaperFromFailedCommit() {
        doThrow(new TransactionSystemException("Synthetic failure")).when(transactions).commit(transaction);
        var result = calculateThroughApplication();
        var production = assertInstanceOf(OrderCalculator.Planned.class, result.production());
        assertEquals(1, production.plan().requiredSheets());
        var unpriced = assertInstanceOf(OrderCalculator.Unpriced.class, production.price());
        assertEquals(CalculationIssue.Code.RATE_READ_FAILED, unpriced.issues().get(0).code());
        assertTrue(result.request().paperDensity().isEmpty());
        assertTrue(result.selectedTotals().isEmpty());
        verify(transactions).commit(transaction);
        verify(paper).findAll();
        verify(printing).findAll();
    }

    private OrderCalculator.Result calculateThroughApplication() {
        var command = new CalculateOrderCommand(
                new CalculateOrderCommand.Dimensions(new BigDecimal("324"), new BigDecimal("487")),
                new CalculateOrderCommand.Dimensions(new BigDecimal("50"), new BigDecimal("90")),
                new BigDecimal("3"), new BigDecimal("2.5"), new CalculateOrderCommand.PaperSelection("paper_prices:8",
                        Optional.of("Paper"), Optional.of(new BigDecimal("300"))),
                Pricing.Chroma.COLOR_ONE_SIDE, new CalculateOrderCommand.NoLamination(), Map.of(), STANDARD,
                PricingEngine.Mode.STANDARD, Pricing.PriceBasis.PRODUCTION,
                Optional.empty(), Optional.empty(), Optional.empty());
        var snapshot = new AtomicReference<CalculatorTechnologySnapshot>();
        new ApplicationContextRunner().withUserConfiguration(CalculatorTechnologyConfiguration.class).run(context ->
                snapshot.set(context.getBean(CalculatorTechnologySource.class).snapshot()));
        var service = new CalculatorOrderService(snapshot::get, source, (principal, action) -> true);
        return assertInstanceOf(CalculateOrderResult.Calculated.class, service.calculate(command, Optional.empty())).result();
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

    @Test
    void applicationPortReadsAndDetachesTheExactPositionInOneTransaction() {
        TariffSource port = source;
        var row = paper(8, 300, "SRA3");
        when(paper.findAll()).thenReturn(List.of(paper(7, 300, "A4"), row));
        doAnswer(invocation -> {
            row.setId(99);
            row.setDensity(999);
            row.setFormat("changed at commit");
            return null;
        }).when(transactions).commit(transaction);

        var found = assertInstanceOf(TariffLookup.Found.class, port.lookupForPricing(positionQuery()));
        assertEquals(new Pricing.Paper("paper_prices:8", 300), found.paper());
        assertEquals("SRA3", found.catalog().paper().get(1).formatLabel());
        assertEquals(BigDecimal.ZERO, found.context().paperPerSheet().rubles());
        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, definition.getValue().getIsolationLevel());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, definition.getValue().getPropagationBehavior());
        verify(paper).findAll();
        verify(printing).findAll();
        verify(transactions).commit(transaction);
        verifyNoMoreInteractions(paper, printing, transactions);
        verifyNoInteractions(standardFilm, agencyFilm, finishing);
    }

    @ParameterizedTest
    @CsvSource({"300", "0", "-1"})
    void idOnlyLookupValidatesTheSelectedDensityAndKeepsTheDetachedCatalog(int density) {
        TariffSource port = source;
        when(paper.findAll()).thenReturn(List.of(paper(7, 250, "A4"), paper(8, density, "SRA3")));
        var lookup = port.lookupForPricing(positionQuery());
        TariffCatalog catalog;
        if (density == 300) {
            var found = assertInstanceOf(TariffLookup.Found.class, lookup);
            assertEquals(new Pricing.Paper("paper_prices:8", 300), found.paper());
            catalog = found.catalog();
        } else {
            var unavailable = assertInstanceOf(TariffLookup.Unavailable.class, lookup);
            assertEquals(1, unavailable.outcome().issues().size());
            var issue = unavailable.outcome().issues().get(0);
            assertEquals(CalculationIssue.Code.INVALID_VALUE, issue.code());
            assertEquals(Optional.of("paper"), issue.field());
            assertEquals(Map.of("rowKey", "paper_prices:8", "densityGramsPerSquareMetre", Integer.toString(density)),
                    issue.parameters());
            catalog = unavailable.catalog().orElseThrow();

            var settings = new PricingEngine.Settings(PricingEngine.Mode.STANDARD, PricingEngine.LongSheetProfile.DEFAULT,
                    Optional.empty());
            var edge = new LayoutInput.EdgesMm(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
            var layout = new LayoutInput(new LayoutInput.SheetSize(BigDecimal.valueOf(324), BigDecimal.valueOf(487)),
                    new LayoutInput.ProductSize(BigDecimal.valueOf(50), BigDecimal.valueOf(90)),
                    new LayoutInput.Settings(edge, edge, edge, new BigDecimal("2.5"), Set.of(LayoutInput.Orientation.AS_GIVEN),
                            Set.of(LayoutInput.Orientation.AS_GIVEN)));
            var knownDensity = new FinishedOrderMass.PaperDensity(BigDecimal.valueOf(300),
                    LaminateSpecification.DensityStatus.CONFIRMED);
            var request = new OrderCalculator.Request(layout, 60, "paper_prices:8", Optional.of(knownDensity),
                    Pricing.Chroma.COLOR_ONE_SIDE, new OrderCalculator.NoLamination(), Map.of(),
                    new OrderCalculator.UnavailableTariffs(unavailable.outcome().issues()), Optional.empty(), Pricing.PriceBasis.PRODUCTION);
            var technology = new ProductionPlanner.Technology(Optional.empty(), Optional.empty());
            var result = OrderCalculator.forContext(technology, CompatibilityProfile.CALCULATOR_1_0, settings).calculate(request);
            var planned = assertInstanceOf(OrderCalculator.Planned.class, result.production());
            assertEquals(List.of(issue), assertInstanceOf(OrderCalculator.Unpriced.class, planned.price()).issues());
            assertTrue(result.selectedTotals().isEmpty());
            var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
            assertEquals(0, BigDecimal.valueOf(81).compareTo(
                    assertInstanceOf(FinishedOrderMass.Available.class, mass.total()).grams()));
        }

        var otherId = new TariffLookup.Query(STANDARD, new TariffLookup.PaperPosition("paper_prices:7"),
                Pricing.Chroma.COLOR_ONE_SIDE, Optional.empty(), Set.of());
        var byId = assertInstanceOf(TariffLookup.Found.class, catalog.lookupForPricing(otherId));
        var byName = assertInstanceOf(TariffLookup.Found.class,
                catalog.lookupForPricing(query(STANDARD, 250, null, Set.of())));
        assertEquals(new Pricing.Paper("paper_prices:7", 250), byId.paper());
        assertEquals(byId.paper(), byName.paper());
        verify(paper).findAll();
        verify(printing).findAll();
        verify(transactions).getTransaction(any());
        verify(transactions).commit(transaction);
        verifyNoMoreInteractions(paper, printing, transactions);
        verifyNoInteractions(standardFilm, agencyFilm, finishing);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void pricingPortKeepsReadAndCommitFailuresDistinctFromMissingRows(boolean failCommit) {
        TariffSource port = source;
        if (failCommit) {
            doThrow(new TransactionSystemException("synthetic commit failure")).when(transactions).commit(transaction);
        } else {
            when(printing.findAll()).thenThrow(new DataAccessResourceFailureException("synthetic read failure"));
        }
        var failure = assertInstanceOf(TariffLookup.Unavailable.class, port.lookupForPricing(positionQuery()));
        assertEquals(CalculationIssue.Code.RATE_READ_FAILED, byField(failure).get("tariffs").code());
        assertTrue(failure.catalog().isEmpty());
        if (failCommit) {
            verify(transactions).commit(transaction);
        } else {
            verify(transactions).rollback(transaction);
        }
    }

    @Test
    void onePricingSnapshotKeepsIndependentTiersAndDoesNotInterpretSra3AsSheetDimensions() {
        TariffSource port = source;
        var film = new OrderCalculator.Film(LaminateSpecification.Surface.MATTE, 125);
        var lamination = new OrderCalculator.RollLamination(film, Optional.empty(), Optional.empty());
        var sheetRate = standardFilm(32, 125);
        sheetRate.setName("Матовая рулонная");
        sheetRate.setCirculationUpTo25(-1);
        when(standardFilm.findAll()).thenReturn(List.of(sheetRate));
        var settings = new PricingEngine.Settings(PricingEngine.Mode.STANDARD, PricingEngine.LongSheetProfile.DEFAULT,
                Optional.empty());
        var query = assertInstanceOf(TariffLookup.Query.class, TariffLookup.Query.forPricing(STANDARD,
                new TariffLookup.PaperPosition("paper_prices:8"), Pricing.Chroma.COLOR_ONE_SIDE, lamination, Set.of(), settings));
        var found = assertInstanceOf(TariffLookup.Found.class, port.lookupForPricing(query));
        var snapshot = new OrderCalculator.AvailableTariffs(found.context(), Optional.of(film));
        var zero = BigDecimal.ZERO;
        var edge = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        var layout = new LayoutInput(new LayoutInput.SheetSize(BigDecimal.valueOf(324), BigDecimal.valueOf(487)),
                new LayoutInput.ProductSize(BigDecimal.valueOf(50), BigDecimal.valueOf(90)),
                new LayoutInput.Settings(edge, edge, edge, new BigDecimal("2.5"), Set.of(LayoutInput.Orientation.AS_GIVEN),
                        Set.of(LayoutInput.Orientation.AS_GIVEN, LayoutInput.Orientation.ROTATED_90)));
        var roll = new RollLaminationEngine.Roll("synthetic", BigDecimal.valueOf(305), 125);
        var material = new LaminateSpecification(roll, Optional.empty(), Optional.empty(), "synthetic",
                BigDecimal.TEN, film.surface(), Optional.empty());
        var technology = new ProductionPlanner.Technology(Optional.of(List.of(LayoutInput.Orientation.AS_GIVEN)),
                Optional.of(List.of(new ProductionPlanner.AvailableRoll(material, 0))));
        var request = new OrderCalculator.Request(layout, 700, found.paper().tariffPositionKey(), Optional.empty(),
                Pricing.Chroma.COLOR_ONE_SIDE, lamination, Map.of(), snapshot, Optional.empty(), Pricing.PriceBasis.COMMERCIAL);
        var result = OrderCalculator.forContext(technology, CompatibilityProfile.CALCULATOR_1_0, settings).calculate(request);
        var actual = assertInstanceOf(OrderCalculator.Planned.class, result.production());
        var commercial = assertInstanceOf(OrderCalculator.Planned.class, result.commercial().orElseThrow());
        assertEquals(26, actual.plan().requiredSheets());
        assertEquals(24, commercial.plan().requiredSheets());
        assertEquals(layout.sheet(), actual.plan().layout().sheet());
        assertEquals(layout.sheet(), commercial.plan().layout().sheet());
        assertEquals("SRA3", found.catalog().paper().get(1).formatLabel());
        var missing = assertInstanceOf(OrderCalculator.Unpriced.class, actual.price());
        assertEquals(CalculationIssue.Code.INVALID_RATE, missing.issues().get(0).code());
        assertEquals("25", missing.issues().get(0).parameters().get("tier"));
        var price = assertInstanceOf(OrderCalculator.Priced.class, commercial.price());
        assertSame(snapshot, price.tariffs());
        assertEquals(10, price.breakdown().orElseThrow().laminationTier().orElseThrow().minimumSheets());
        assertTrue(result.selectedTotals().isPresent());
        assertTrue(result.withPriceBasis(Pricing.PriceBasis.PRODUCTION).selectedTotals().isEmpty());
        verify(paper).findAll();
        verify(printing).findAll();
        verify(standardFilm).findAll();
        verify(transactions).getTransaction(any());
        verify(transactions).commit(transaction);
        verifyNoMoreInteractions(paper, printing, standardFilm, transactions);
        verifyNoInteractions(agencyFilm, finishing);
    }

    private static TariffLookup.Query positionQuery() {
        return new TariffLookup.Query(STANDARD, new TariffLookup.PaperPosition("paper_prices:8"),
                Pricing.Chroma.COLOR_ONE_SIDE, Optional.empty(), Set.of());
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
