package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorOrderService;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.PaperPositionSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.config.CalculatorTechnologyConfiguration;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.RollLaminationEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.data.LegacyPaperPositionSource;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperPricesRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy.Action.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CalculatorReferenceControllerTest {
    private static final String API = "/api/calculator/v2";
    private static final String PAPER = API + "/paper-positions";
    private static final String CAPABILITIES = API + "/capabilities";
    private static final String PROPERTIES = "ape.calculator-v2.technology.";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ApplicationContextRunner CONTEXT = new ApplicationContextRunner()
            .withUserConfiguration(CalculatorTechnologyConfiguration.class);
    private static CalculatorTechnologySnapshot approved;
    private static CalculatorAccessPolicy publicPolicy;

    private final PaperPricesRepository repository = mock(PaperPricesRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final SimpleTransactionStatus transaction = new SimpleTransactionStatus();
    private final CalculatorTechnologySource technology = mock(CalculatorTechnologySource.class);
    private final TariffSource tariffs = mock(TariffSource.class);
    private final PaperPositionSource paper = new LegacyPaperPositionSource(repository, transactions);

    @BeforeAll
    static void getProductionDefaultsAndPolicy() {
        CONTEXT.run(context -> {
            approved = context.getBean(CalculatorTechnologySource.class).snapshot();
            publicPolicy = context.getBean(CalculatorAccessPolicy.class);
        });
    }

    @BeforeEach
    void stubSources() {
        when(technology.snapshot()).thenReturn(approved);
        when(transactions.getTransaction(any())).thenReturn(transaction);
    }

    @Test
    void paperGroupsExactNamesAndDensitiesAndReadsOnlyOneProjectionPerGet() throws Exception {
        var rows = new ArrayList<>(List.of(row(25, "Мелованная", 300, "SRA3"),
                row(3, "Мелованная", 130, "A4"), row(10, "Мелованная", 300, "A3"),
                row(2, "Мелованная", 300, "SRA3"), row(8, "Мёлованная", 300, "SRA3"),
                row(30, "  alpha — бумага  ", 130, "label"),
                row(31, "МЕЛОВАННАЯ", 130, "A4")));
        when(repository.findCatalogRows()).thenReturn(rows);
        var mvc = mvc(publicPolicy);

        var wire = catalog(mvc, PAPER);
        assertEquals(List.of("  alpha — бумага  ", "МЕЛОВАННАЯ", "Мелованная", "Мёлованная"),
                values(wire.get("materials"), "name"));
        assertTrue(wire.at("/materials/0/densities/0/positions/0/historicalFormatLabel").isMissingNode());
        var densities = wire.at("/materials/2/densities");
        assertEquals(130, densities.get(0).get("densityGsm").intValue());
        var group = densities.get(1);
        assertEquals(300, group.get("densityGsm").intValue());
        assertTrue(group.get("ambiguous").booleanValue());
        assertTrue(group.get("requiresPriceListReview").booleanValue());
        assertEquals(List.of("paper_prices:2", "paper_prices:10", "paper_prices:25"),
                values(group.get("positions"), "positionKey"));
        assertEquals(List.of("SRA3", "A3", "SRA3"), values(group.get("positions"), "historicalFormatLabel"));
        assertEquals(Set.of("positionKey", "historicalFormatLabel"),
                group.at("/positions/0").properties().stream().map(java.util.Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()));
        assertNoPrivateFields(wire);

        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, definition.getValue().getPropagationBehavior());
        verify(transactions).commit(transaction);
        verify(repository).findCatalogRows();
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(technology, tariffs);

        Collections.reverse(rows);
        assertEquals(wire, catalog(mvc, PAPER));
        verify(repository, times(2)).findCatalogRows();
    }

    @ParameterizedTest
    @CsvSource({"'SRA3', 'SRA3', true, false", "'SRA3', 'A3', false, true", "'SRA3', , true, true",
            "'A3', ' a3 ', true, false"})
    void ambiguityRetainsAllIdsAndOnlyUsefulHistoricalLabels(String first, String second, boolean review,
                                                            boolean show) throws Exception {
        when(repository.findCatalogRows()).thenReturn(List.of(row(1, "Paper", 300, first), row(2, "Paper", 300, second)));
        var group = catalog(mvc(publicPolicy), PAPER).at("/materials/0/densities/0");
        assertTrue(group.get("ambiguous").booleanValue());
        assertEquals(review, group.get("requiresPriceListReview").booleanValue());
        assertEquals(List.of("paper_prices:1", "paper_prices:2"), values(group.get("positions"), "positionKey"));
        assertEquals(show, group.at("/positions/0").has("historicalFormatLabel"));
    }

    @Test
    void emptyPaperCatalogIsACompleteHttp200() throws Exception {
        when(repository.findCatalogRows()).thenReturn(List.of());
        assertTrue(catalog(mvc(publicPolicy), PAPER).get("materials").isEmpty());
        verify(repository).findCatalogRows();
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(technology, tariffs);
    }

    @ParameterizedTest
    @CsvSource({"0,Paper,300", "2,'   ',300", "2,,300", "2,Paper,0", "2,Paper,-1", "2,Paper,", "1,Paper,300"})
    void malformedPaperRowsFailTheWholeCatalog(int id, String name, Integer density) throws Exception {
        when(repository.findCatalogRows()).thenReturn(List.of(row(1, "Valid", 130, "A3"), row(id, name, density, null)));
        problem(mvc(publicPolicy), PAPER, 503, "CONTEXT_UNAVAILABLE", "paper");
        verify(repository).findCatalogRows();
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(technology, tariffs);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failureOfPaperReadOrCommitLeavesCapabilitiesIndependent(boolean failCommit) throws Exception {
        when(repository.findCatalogRows()).thenReturn(List.of(row(1, "Paper", 130, "A3")));
        if (failCommit) {
            doThrow(new TransactionSystemException("PRIVATE_SQL")).when(transactions).commit(transaction);
        } else {
            when(repository.findCatalogRows()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
        }
        var mvc = mvc(publicPolicy);
        problem(mvc, PAPER, 503, "CONTEXT_UNAVAILABLE", "paper");
        verifyNoInteractions(technology, tariffs);
        assertEquals("AVAILABLE", catalog(mvc, CAPABILITIES).at("/lamination/catalogStatus").textValue());
        verify(technology).snapshot();
        verify(repository).findCatalogRows();
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(tariffs);
    }

    @Test
    void unavailableTechnologyLeavesPaperCatalogIndependent() throws Exception {
        when(technology.snapshot()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
        var mvc = mvc(publicPolicy);
        problem(mvc, CAPABILITIES, 503, "CONTEXT_UNAVAILABLE", "technology");
        verifyNoInteractions(repository, transactions, tariffs);
        assertTrue(catalog(mvc, PAPER).get("materials").isEmpty());
    }

    @Test
    void unexpectedErrorAndExplicitPolicyDenialStayLocalAndNeutral() throws Exception {
        when(technology.snapshot()).thenReturn(null);
        problem(mvc(publicPolicy), CAPABILITIES, 503, "CONTEXT_UNAVAILABLE", "technology");
        when(technology.snapshot()).thenReturn(approved);
        CalculatorAccessPolicy denial = (principal, action) -> { throw new AccessDeniedException("PRIVATE_SQL"); };
        problem(mvc(denial), CAPABILITIES, 403, "ACCESS_DENIED", "access");
        when(repository.findCatalogRows()).thenThrow(new IllegalStateException("PRIVATE_SQL"));
        problem(mvc(publicPolicy), PAPER, 500, "INTERNAL_ERROR", null);
    }

    @Test
    void publicCapabilitiesExposeActualRollsAndSeparateConditionalWidth() throws Exception {
        var result = catalog(mvc(publicPolicy), CAPABILITIES);
        assertEquals(List.of("STANDARD", "PRO"), values(result.get("modes"), "mode"));
        assertEquals(List.of("STANDARD", "AGENCY"), strings(result.get("priceLists")));
        assertTrue(result.at("/modes/0/manualOverrides").isEmpty());
        assertEquals(List.of("rollWidthMm", "productOrientation", "longSheetMultiplier", "sheetMm", "intervalMm"), strings(result.at("/modes/1/manualOverrides")));
        assertEquals(List.of("4+0", "4+4", "4+1", "1+0", "1+1", "0+0"), values(result.get("chromaOptions"), "code"));
        assertEquals("Без печати", result.at("/chromaOptions/5/label").textValue());
        assertTrue(result.at("/defaults/chroma").isNull());
        assertEquals("324", result.at("/defaults/sheetMm/width").textValue());
        assertEquals("487", result.at("/defaults/sheetMm/height").textValue());
        assertEquals("324", result.at("/defaults/longSheetMm/width").textValue());
        assertEquals("650", result.at("/defaults/longSheetMm/height").textValue());
        assertEquals("2", result.at("/defaults/nominalBleedMm").textValue());
        assertEquals("3", result.at("/defaults/standardCutIntervalMm").textValue());
        assertEquals("2.5", result.at("/defaults/businessCardCutIntervalMm").textValue());
        assertEquals("AUTOMATIC", result.at("/defaults/overrides").textValue());
        assertEquals(List.of("AS_GIVEN", "ROTATED_90"), strings(result.at("/defaults/productOrientations")));
        assertEquals(2, result.at("/lamination/sides").intValue());
        assertEquals("AVAILABLE", result.at("/lamination/catalogStatus").textValue());
        var ordinary = result.at("/lamination/ordinary");
        assertEquals(8, ordinary.size());
        int combinations = 0;
        var seen = new java.util.HashSet<String>();
        for (var film : ordinary) {
            int thickness = film.get("thicknessMicrons").intValue();
            assertTrue(seen.add(film.get("surface").textValue() + thickness));
            var widths = strings(film.get("physicalWidthsMm"));
            combinations += widths.size();
            assertEquals("330", film.get("standardBasisWidthMm").textValue());
            assertTrue(film.get("standardProductionWidthAvailable").booleanValue());
            switch (thickness) {
                case 32, 75 -> {
                    assertEquals(List.of("305", "330"), widths);
                    assertEquals("330", film.get("standardProductionWidthMm").textValue());
                    assertNull(film.get("proConditionalWidthMm").textValue());
                }
                case 125, 250 -> {
                    assertEquals(List.of("305"), widths);
                    assertEquals("305", film.get("standardProductionWidthMm").textValue());
                    assertEquals("330", film.get("proConditionalWidthMm").textValue());
                }
                default -> fail("Unexpected thickness " + thickness);
            }
        }
        assertEquals(12, combinations);
        var special = result.at("/lamination/special");
        assertEquals(List.of("holographic", "silk-feel", "silk-feel-ultra-bond"), values(special, "materialKey"));
        assertEquals(List.of("Голографическая", "Silk Feel", "Silk Feel Ultra Bond"), values(special, "name"));
        assertEquals(List.of("330", "330", "330"), values(special, "physicalWidthMm"));
        assertEquals(List.of("NOT_CONFIGURED", "NOT_CONFIGURED", "NOT_CONFIGURED"), values(special, "tariffMappingStatus"));
        assertEquals(42, special.get(2).get("thicknessMicrons").intValue());
        assertEquals(List.of("CUTTING", "ROUND_CORNERS", "BADGE_HOLE", "CREASING", "FOLDING", "PERFORATION", "DRILLING"),
                values(result.get("finishingOperations"), "operation"));
        assertEquals(List.of("BINARY", "BINARY", "BINARY", "NON_NEGATIVE_INTEGER", "NON_NEGATIVE_INTEGER",
                "NON_NEGATIVE_INTEGER", "NON_NEGATIVE_INTEGER"), values(result.get("finishingOperations"), "quantityKind"));
        assertNoPrivateFields(result);
        verify(technology).snapshot();
        verifyNoMoreInteractions(technology);
        verifyNoInteractions(repository, transactions, tariffs);
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,UNKNOWN", "EMPTY,EMPTY"})
    void unknownAndKnownEmptyCatalogsNeverInventPhysicalRolls(String config, String expected) throws Exception {
        when(technology.snapshot()).thenReturn(snapshot(PROPERTIES + "catalog-state=" + config));
        var result = catalog(mvc(publicPolicy), CAPABILITIES);
        assertEquals(expected, result.at("/lamination/catalogStatus").textValue());
        assertTrue(result.at("/lamination/ordinary").isEmpty());
        assertTrue(result.at("/lamination/special").isEmpty());
    }

    @Test
    void modifiedSnapshotPreservesExactDecimalsAndPublicLabelWithoutExposingTariffOrArticle() throws Exception {
        var configured = snapshot(PROPERTIES + "default-sheet-height-mm=512.1234567890123456789",
                PROPERTIES + "standard-cut-interval-mm=4", PROPERTIES + "feed-policy=LONG_EDGE_FIRST",
                PROPERTIES + "special-film-tariff-names.silk-feel=PRIVATE_TARIFF",
                PROPERTIES + "material-details.silk-feel.name-or-article=PRIVATE_ARTICLE");
        var subset = configured.rollCatalog().orElseThrow().stream()
                .filter(row -> Set.of("glossy-32-305", "silk-feel").contains(row.material().roll().materialKey())).toList();
        var changed = new CalculatorTechnologySnapshot(configured.compatibilityProfile(), configured.defaultSheet(), configured.longSheet(),
                configured.standardCutIntervalMm(), configured.businessCardCutIntervalMm(), configured.nominalBleedMm(),
                configured.feedPolicy(), Optional.of(subset), configured.specialWidths(),
                new PricingEngine.LongSheetProfile(new BigDecimal("500.0001"), 40, new BigDecimal("2.1"), new BigDecimal("1.2")),
                configured.specialFilmTariffNames(), configured.specialFilmDisplayNames());
        when(technology.snapshot()).thenReturn(changed);
        var result = catalog(mvc(publicPolicy), CAPABILITIES);
        assertEquals("512.1234567890123456789", result.at("/defaults/sheetMm/height").textValue());
        assertEquals("4", result.at("/defaults/standardCutIntervalMm").textValue());
        assertEquals("LONG_EDGE_FIRST", result.at("/defaults/laminationFeedPolicy").textValue());
        assertEquals("500.0001", result.at("/longSheet/thresholdMm").textValue());
        assertEquals(40, result.at("/longSheet/smallRunMaximumSheets").intValue());
        assertEquals(1, result.at("/lamination/ordinary").size());
        assertEquals(List.of("305"), strings(result.at("/lamination/ordinary/0/physicalWidthsMm")));
        assertFalse(result.at("/lamination/ordinary/0/standardProductionWidthAvailable").booleanValue());
        assertEquals(1, result.at("/lamination/special").size());
        assertEquals("Silk Feel", result.at("/lamination/special/0/name").textValue());
        assertEquals("CONFIGURED", result.at("/lamination/special/0/tariffMappingStatus").textValue());
        assertNoPrivateFields(result);
        verifyNoInteractions(repository, transactions, tariffs);
    }

    @Test
    void principalBasedPolicyUsesServerPrincipalAndRejectsClientRoleClaims() throws Exception {
        Principal real = () -> "server actor";
        CalculatorAccessPolicy policy = (principal, action) -> principal.filter(real::equals).isPresent()
                && Set.of(PRO_MODE, FORCED_PRODUCT_ORIENTATION, MANUAL_LONG_SHEET_MULTIPLIER).contains(action);
        var mvc = mvc(policy);
        var anonymous = JSON.readTree(mvc.perform(get(CAPABILITIES).param("role", "ADMIN").header("X-User", "server actor"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertEquals(List.of("STANDARD"), values(anonymous.get("modes"), "mode"));
        var authenticated = JSON.readTree(mvc.perform(get(CAPABILITIES).principal(real).header("X-Role", "ADMIN"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(List.of("STANDARD", "PRO"), values(authenticated.get("modes"), "mode"));
        assertEquals(List.of("STANDARD"), strings(authenticated.get("priceLists")));
        assertEquals(List.of("productOrientation", "longSheetMultiplier"), strings(authenticated.at("/modes/1/manualOverrides")));
        for (var film : authenticated.at("/lamination/ordinary")) {
            assertNull(film.path("proConditionalWidthMm").textValue());
        }
        verify(technology, times(2)).snapshot();
        verifyNoInteractions(repository, transactions, tariffs);
    }

    @Test
    void capabilitiesAreActionHintsAndEachPostStillChecksTheActualOrder() throws Exception {
        CalculatorAccessPolicy restriction = new CalculatorAccessPolicy() {
            @Override
            public boolean permits(Optional<Principal> who, Action action) {
                return true;
            }

            @Override
            public boolean permitsCalculation(Optional<Principal> who, PricingEngine.Mode mode,
                                             TariffContext.Type type, Set<ManualOverride> overrides) {
                return type != TariffContext.Type.AGENCY && CalculatorAccessPolicy.super
                        .permitsCalculation(who, mode, type, overrides);
            }
        };
        var mvc = mvc(restriction);
        assertEquals(List.of("STANDARD", "AGENCY"), strings(catalog(mvc, CAPABILITIES).get("priceLists")));
        var command = """
                {"productMm":{"width":"50","height":"90"},
                 "quantity":60,"paper":{"positionKey":"paper_prices:1"},
                 "chroma":"0+0","lamination":{"kind":"NONE"},"operations":{},"priceList":"AGENCY",
                 "mode":"PRO","priceBasis":"PRODUCTION"}
                """;
        mvc.perform(post(API + "/calculate").contentType("application/json").content(command))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verify(technology).snapshot();
        verifyNoInteractions(repository, transactions, tariffs);
    }

    @ParameterizedTest
    @CsvSource({"matte-125-305,330,125", "matte-32-330,305,32", "silk-feel,305,28"})
    void getAndPostBothRejectConflictingPhysicalMaterials(String key, String width, int thickness) throws Exception {
        var original = roll(key);
        var conflict = withWidth(original, width);
        when(technology.snapshot()).thenReturn(withRolls(List.of(original, conflict)));
        var mvc = mvc(publicPolicy);
        var capabilities = catalog(mvc, CAPABILITIES).get("lamination");
        assertEquals("CONFLICTING", capabilities.get("catalogStatus").textValue());
        assertTrue(capabilities.get("ordinary").isEmpty());
        assertTrue(capabilities.get("special").isEmpty());
        assertNoPrivateFields(capabilities);
        verify(technology).snapshot();
        verifyNoInteractions(tariffs, repository, transactions);

        corePriceUnavailable();
        var calculated = calculateFilm(mvc, key, thickness);
        assertConflict(calculated);
        if (thickness == 125) {
            assertEquals("PLANNED", calculated.at("/commercial/status").textValue());
            assertFalse(calculated.at("/selection/commercialSelectable").booleanValue());
        }

        when(technology.snapshot()).thenReturn(withRolls(List.of(conflict, original)));
        assertEquals(capabilities, catalog(mvc, CAPABILITIES).get("lamination"));
        assertEquals(calculated, calculateFilm(mvc, key, thickness));
        verify(technology, times(4)).snapshot();
        verify(tariffs, times(2)).lookupForPricing(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"305", "305.00"})
    void duplicateOrNumericallyEquivalentRollsRemainAvailable(String duplicateWidth) throws Exception {
        var original = roll("matte-125-305");
        var duplicate = withWidth(original, duplicateWidth);
        when(technology.snapshot()).thenReturn(withRolls(List.of(duplicate, original)));
        var mvc = mvc(publicPolicy);
        var capabilities = catalog(mvc, CAPABILITIES).get("lamination");
        assertEquals("AVAILABLE", capabilities.get("catalogStatus").textValue());
        assertEquals(1, capabilities.get("ordinary").size());
        assertEquals(List.of("305"), strings(capabilities.at("/ordinary/0/physicalWidthsMm")));
        corePriceUnavailable();
        var calculated = calculateFilm(mvc, "matte-125-305", 125);
        assertEquals("PLANNED", calculated.at("/production/status").textValue());
        assertFalse(values(calculated.at("/production/diagnostics"), "code").contains("CONFLICTING_ROLL_MATERIAL"));
        when(technology.snapshot()).thenReturn(withRolls(List.of(original, duplicate)));
        assertEquals(capabilities, catalog(mvc, CAPABILITIES).get("lamination"));
        assertEquals(calculated, calculateFilm(mvc, "matte-125-305", 125));
    }

    @Test
    void mixedCatalogRetainsIndependentUsableMaterials() throws Exception {
        var original = roll("matte-125-305");
        when(technology.snapshot()).thenReturn(withRolls(List.of(original, withWidth(original, "330"),
                roll("matte-32-330"), roll("silk-feel"))));
        var mvc = mvc(publicPolicy);
        var capabilities = catalog(mvc, CAPABILITIES).get("lamination");
        assertEquals("CONFLICTING", capabilities.get("catalogStatus").textValue());
        assertEquals(1, capabilities.get("ordinary").size());
        assertEquals(32, capabilities.at("/ordinary/0/thicknessMicrons").intValue());
        assertEquals(List.of("330"), strings(capabilities.at("/ordinary/0/physicalWidthsMm")));
        assertEquals(List.of("silk-feel"), values(capabilities.get("special"), "materialKey"));
        corePriceUnavailable();
        assertConflict(calculateFilm(mvc, "matte-125-305", 125));
        assertEquals("PLANNED", calculateFilm(mvc, "matte-32-330", 32).at("/production/status").textValue());
        assertEquals("PLANNED", calculateFilm(mvc, "silk-feel", 28).at("/production/status").textValue());
    }

    private void corePriceUnavailable() {
        var issue = new CalculationIssue(CalculationIssue.Code.MISSING_RATE, Optional.of("lamination"), java.util.Map.of());
        var row = new TariffCatalog.PaperRate("paper_prices:1", "Synthetic", 300, "SRA3",
                new TariffContext.Rate("synthetic", BigDecimal.ZERO));
        var catalog = new TariffCatalog(TariffContext.Type.STANDARD, List.of(row), List.of(), List.of(), List.of(),
                false, false);
        var unavailable = new TariffLookup.Unavailable(
                new Pricing.DataUnavailable(List.of(issue), Optional.empty(), Optional.empty()), Optional.of(catalog));
        when(tariffs.lookupForPricing(any())).thenReturn(unavailable);
        when(tariffs.lookupForPricing(any(), any())).thenReturn(unavailable);
    }

    private static void assertConflict(JsonNode calculated) {
        assertEquals("NO_PLAN", calculated.at("/production/status").textValue());
        assertTrue(values(calculated.at("/production/diagnostics"), "code").contains("CONFLICTING_ROLL_MATERIAL"));
    }

    private static JsonNode calculateFilm(MockMvc mvc, String key, int thickness) throws Exception {
        String film = key.equals("silk-feel")
                ? "{\"kind\":\"SPECIAL\",\"materialKey\":\"silk-feel\",\"thicknessMicrons\":" + thickness + "}"
                : "{\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":" + thickness + "}";
        var command = """
                {"productMm":{"width":"50","height":"90"},
                 "quantity":60,"paper":{"positionKey":"paper_prices:1"},
                 "chroma":"0+0","lamination":%s,"operations":{},"priceList":"STANDARD",
                 "mode":"STANDARD","priceBasis":"PRODUCTION"}
                """.formatted(film);
        return JSON.readTree(mvc.perform(post(API + "/calculate").contentType("application/json").content(command))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private static ProductionPlanner.AvailableRoll roll(String key) {
        return approved.rollCatalog().orElseThrow().stream()
                .filter(row -> row.material().roll().materialKey().equals(key)).findFirst().orElseThrow();
    }

    private static ProductionPlanner.AvailableRoll withWidth(ProductionPlanner.AvailableRoll entry, String width) {
        var current = entry.material();
        var newRoll = new RollLaminationEngine.Roll(current.roll().materialKey(), new BigDecimal(width),
                current.roll().thicknessMicrons());
        return new ProductionPlanner.AvailableRoll(new LaminateSpecification(newRoll, current.manufacturer(),
                current.supplier(), current.nameOrArticle(), current.lengthMetres(), current.surface(),
                current.arealDensity()), entry.priority());
    }

    private static CalculatorTechnologySnapshot withRolls(List<ProductionPlanner.AvailableRoll> rows) {
        return new CalculatorTechnologySnapshot(approved.compatibilityProfile(), approved.defaultSheet(), approved.longSheet(),
                approved.standardCutIntervalMm(), approved.businessCardCutIntervalMm(), approved.nominalBleedMm(),
                approved.feedPolicy(), Optional.of(rows), approved.specialWidths(), approved.longSheetProfile(),
                approved.specialFilmTariffNames(), approved.specialFilmDisplayNames());
    }

    @Test
    void capabilitiesAndCalculateUseTheSameConfiguredAutomaticDefaults() throws Exception {
        when(technology.snapshot()).thenReturn(snapshot(PROPERTIES + "default-sheet-height-mm=420",
                PROPERTIES + "long-sheet-height-mm=720.125", PROPERTIES + "standard-cut-interval-mm=4"));
        var mvc = mvc(publicPolicy);
        var defaults = catalog(mvc, CAPABILITIES).get("defaults");
        assertEquals("420", defaults.at("/sheetMm/height").textValue());
        assertEquals("720.125", defaults.at("/longSheetMm/height").textValue());
        assertEquals("PRIMARY_THEN_LONG_IF_DOES_NOT_FIT", defaults.get("sheetSelectionPolicy").textValue());
        verifyNoInteractions(tariffs, repository);
        corePriceUnavailable();
        var body = """
                {"productMm":{"width":"200","height":"500"},"quantity":1,"paper":{"positionKey":"paper_prices:1"},
                 "chroma":"0+0","lamination":{"kind":"NONE"},"operations":{},"priceList":"STANDARD",
                 "mode":"STANDARD","priceBasis":"PRODUCTION"}
                """;
        mvc.perform(post(API + "/calculate").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.order.sheetMm.height").value("720.125"))
                .andExpect(jsonPath("$.order.intervalMm").value("4"));
        verify(technology, times(2)).snapshot();
        verify(tariffs).lookupForPricing(any(), any());
    }

    @ParameterizedTest
    @CsvSource({"MANUAL_SHEET_SIZE,sheetMm", "MANUAL_CUT_INTERVAL,intervalMm"})
    void capabilitiesHideAnIndependentlyDeniedProActionAndPostEnforcesIt(String denied, String field) throws Exception {
        var mvc = mvc((principal, action) -> !action.name().equals(denied));
        var modes = catalog(mvc, CAPABILITIES).get("modes");
        var allowed = strings(modes.get(1).get("manualOverrides"));
        assertFalse(allowed.contains(field));
        assertTrue(allowed.contains(field.equals("sheetMm") ? "intervalMm" : "sheetMm"));
        var override = field.equals("sheetMm") ? "\"sheetMm\":{\"width\":\"324\",\"height\":\"487\"}" : "\"intervalMm\":\"2.5\"";
        var body = """
                {"productMm":{"width":"50","height":"90"},"quantity":1,"paper":{"positionKey":"paper_prices:1"},
                 "chroma":"0+0","lamination":{"kind":"NONE"},"operations":{},"priceList":"STANDARD",
                 "mode":"PRO","priceBasis":"PRODUCTION",%s}
                """.formatted(override);
        mvc.perform(post(API + "/calculate").contentType("application/json").content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verify(technology).snapshot();
        verifyNoInteractions(tariffs, repository);
    }

    private MockMvc mvc(CalculatorAccessPolicy policy) {
        return MockMvcBuilders.standaloneSetup(new CalculatorReferenceController(paper, technology, policy),
                        new CalculatorV2Controller(new CalculatorOrderService(technology, tariffs, policy)))
                .setControllerAdvice(new CalculatorV2ErrorHandler()).build();
    }

    private static CalculatorTechnologySnapshot snapshot(String... options) {
        var snapshot = new AtomicReference<CalculatorTechnologySnapshot>();
        CONTEXT.withPropertyValues(options).run(context ->
                snapshot.set(context.getBean(CalculatorTechnologySource.class).snapshot()));
        return snapshot.get();
    }

    private static JsonNode catalog(MockMvc mvc, String path) throws Exception {
        return JSON.readTree(mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(content().contentType("application/json")).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray());
    }

    private static void problem(MockMvc mvc, String path, int status, String code, String field) throws Exception {
        var result = JSON.readTree(mvc.perform(get(path)).andExpect(status().is(status))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value(code))
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(field, result.at("/diagnostics/0/field").textValue());
        assertNoPrivateFields(result);
    }

    private static List<String> values(JsonNode nodes, String field) {
        return StreamSupport.stream(nodes.spliterator(), false).map(value -> value.get(field).textValue()).toList();
    }

    private static List<String> strings(JsonNode nodes) {
        return StreamSupport.stream(nodes.spliterator(), false).map(JsonNode::textValue).toList();
    }

    private static void assertNoPrivateFields(JsonNode result) {
        for (String secret : List.of("PRIVATE_SQL", "PRIVATE_TARIFF", "PRIVATE_ARTICLE", "priceAgency", "pricePerSheet",
                "paperRubles", "manufacturer", "supplier", "arealDensity", "stackTrace", "warehouse", "reserve")) {
            assertFalse(result.toString().contains(secret), secret);
        }
    }

    private static PaperPricesRepository.CatalogRow row(int id, String name, Integer density, String format) {
        return new PaperPricesRepository.CatalogRow() {
            @Override public int getId() { return id; }
            @Override public String getName() { return name; }
            @Override public Integer getDensityGsm() { return density; }
            @Override public String getHistoricalFormatLabel() { return format; }
        };
    }
}
