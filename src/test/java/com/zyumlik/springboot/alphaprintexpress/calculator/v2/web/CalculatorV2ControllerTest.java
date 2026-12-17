package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorOrderService;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.config.CalculatorTechnologyConfiguration;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.data.LegacyTariffSource;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CalculatorV2ControllerTest {
    private static final String PATH = "/api/calculator/v2/calculate";
    private static final String CARDS = """
            {
              "productMm":{"width":"50","height":"90"},
              "quantity":60,
              "paper":{"positionKey":"paper_prices:8","expectedName":"Мелованная","expectedDensityGsm":300},
              "chroma":"4+0",
              "lamination":{"kind":"ORDINARY","surface":"MATTE","thicknessMicrons":125},
              "operations":{"CUTTING":1},
              "priceList":"STANDARD",
              "mode":"STANDARD",
              "priceBasis":"PRODUCTION"
            }
            """;
    private static final String FILM = "{\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":125}";
    private static final String NO_FILM = "{\"kind\":\"NONE\"}";
    private static final String SILVER_FILM_PAPER = "С/к плёнка мат серебро";
    private static CalculatorTechnologySnapshot approved;

    private final ObjectMapper json = new ObjectMapper();
    private final PaperPricesRepository paper = mock(PaperPricesRepository.class);
    private final PriceOfPrintingRepository printing = mock(PriceOfPrintingRepository.class);
    private final PriceOfLaminationRepository standardFilm = mock(PriceOfLaminationRepository.class);
    private final PriceOfLaminationAgencyRepository agencyFilm = mock(PriceOfLaminationAgencyRepository.class);
    private final PostPrintingProcessingRepository finishing = mock(PostPrintingProcessingRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final SimpleTransactionStatus transaction = new SimpleTransactionStatus();
    private final CalculatorTechnologySource technology = mock(CalculatorTechnologySource.class);
    private final CalculatorAccessPolicy policy = spy(new CalculatorAccessPolicy() {
        @Override
        public boolean permits(Optional<Principal> principal, Action action) {
            return true;
        }
    });
    private final TariffSource tariffs = spy(new LegacyTariffSource(paper, printing, standardFilm, agencyFilm,
            finishing, transactions));
    private final CalculatorOrderService service = spy(new CalculatorOrderService(technology, tariffs, policy));
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CalculatorV2Controller(service))
            .setControllerAdvice(new CalculatorV2ErrorHandler()).build();

    @BeforeAll
    static void readApprovedTechnology() {
        new ApplicationContextRunner().withUserConfiguration(CalculatorTechnologyConfiguration.class)
                .run(context -> approved = context.getBean(CalculatorTechnologySource.class).snapshot());
    }

    @BeforeEach
    void setUp() {
        when(technology.snapshot()).thenReturn(approved);
        when(transactions.getTransaction(any())).thenReturn(transaction);
        when(paper.findAll()).thenReturn(List.of(paperRow(10)));
        when(printing.findAll()).thenReturn(List.of(colorRow(4), monoRow(3)));
        var film = new PriceOfLamination();
        film.setId(11);
        film.setName("Матовая рулонная");
        film.setMicrons(125);
        film.setCirculationUpTo1(6);
        film.setCirculationUpTo10(6);
        film.setCirculationUpTo25(6);
        film.setCirculationUpTo50(6);
        when(standardFilm.findAll()).thenReturn(List.of(film));
        var cut = new PostPrintingProcessing();
        cut.setId(12);
        cut.setName("Резка");
        cut.setServiceType("за изделие");
        cut.setPrice(1);
        when(finishing.findAll()).thenReturn(List.of(cut));
    }

    @ParameterizedTest
    @CsvSource({"Color Copy/Colotech,200", "Color Copy/Colotech,300",
            "С/к плёнка белая и прозрачная,200", "С/к плёнка белая и прозрачная,300",
            SILVER_FILM_PAPER + ",200", SILVER_FILM_PAPER + ",300",
            "Пластик белый Синк,200", "Пластик белый Синк,300",
            "Пластик прозрачный Кернау,200", "Пластик прозрачный Кернау,300"})
    void automaticSra3UsesExactTariffNameAtEveryDensity(String name, int density) throws Exception {
        usePaper(name, density, "A3");
        var result = quote(unprintedCards(name, density, 1000));
        assertSheet(result, "320", "450", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertBranch(result, "production", "24", 42, "1420", "1.4", "1400");
        assertGrams(result, "/mass/paper", density == 200 ? "900" : "1350", "CONFIRMED");
        assertSingleRead();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Мелованная", "Color Copy/Colotech тест", "Самоклеящаяся бумага",
            SILVER_FILM_PAPER + " тест"})
    void ordinaryPaperAndSimilarNamesKeepTheStandardSheetDespiteAnSra3Label(String name) throws Exception {
        usePaper(name, 300, "SRA3");
        var result = quote(unprintedCards(name, 300, 1000));
        assertSheet(result, "324", "487", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertBranch(result, "production", "30", 34, "1340", "1.3", "1300");
        assertSingleRead();
    }

    @Test
    void oversizedSra3ReadsOnlyPaperAndNeverUsesTheOrdinaryLongSheet() throws Exception {
        usePaper("Color Copy/Colotech", 300, "SRA4");
        var command = unlaminated("200", "500").replace("Мелованная", "Color Copy/Colotech");
        var result = problem(postJson(command), 422, "INVALID_COMMAND");
        assertCodes(result.at("/diagnostics"), "NO_AUTOMATIC_SHEET_FITS");
        assertTrue(result.at("/diagnostics/0/message").asText().contains("320×450"));
        verify(paper).findAll();
        verify(transactions).getTransaction(any());
        verify(transactions).commit(transaction);
        verifyNoInteractions(printing, standardFilm, agencyFilm, finishing);
    }

    @Test
    void clientNameCannotDisguiseRestrictedPaperAndMissingExpectationStillUsesTheProfile() throws Exception {
        usePaper("Color Copy/Colotech", 300, "A3");
        var command = unlaminated("50", "90");
        var stale = quote(command);
        assertSheet(stale, "320", "450", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertText(stale, "/production/price/status", "UNAVAILABLE");
        assertCodes(stale.at("/production/price/diagnostics"), "STALE_PAPER_SELECTION");
        var idOnly = quote(command.replace("\"expectedName\":\"Мелованная\",", ""));
        assertSheet(idOnly, "320", "450", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertText(idOnly, "/production/price/status", "AVAILABLE");
    }

    @ParameterizedTest
    @CsvSource({"32,330", "125,305", "250,305"})
    void ordinaryAndThickLaminationKeepThePhysicalSra3Sheet(int thickness, String actualRoll) throws Exception {
        usePaper("Пластик белый Синк", 300, "A3");
        var film = standardFilm.findAll().get(0);
        film.setMicrons(thickness);
        clearInvocations(standardFilm);
        var result = quote(CARDS.replace("Мелованная", "Пластик белый Синк")
                .replace("\"thicknessMicrons\":125", "\"thicknessMicrons\":" + thickness));
        assertSheet(result, "320", "450", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertText(result, "/production/lamination/rollWidthMm", actualRoll);
        assertText(result, "/production/price/status", "AVAILABLE");
        assertText(result, "/mass/total/status", "ESTIMATED");
        if (thickness != 32) assertWidthWarning(result);
        assertSingleRead();
    }

    @Test
    void agentPriceUsesTheSameMaterialProfileAndItsOwnRates() throws Exception {
        usePaper("Color Copy/Colotech", 300, "A3");
        var result = quote(unprintedCards("Color Copy/Colotech", 300, 1000)
                .replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"AGENCY\""));
        assertSheet(result, "320", "450", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertBranch(result, "production", "24", 42, "1378", "1.4", "1400");
        assertDecimalText(result, "/production/price/details/paperRubles", "378");
        assertSingleRead();
    }

    @ParameterizedTest
    @CsvSource({"320,450,false", "450.0,320.00,false", "324,487,true", "324,650,true"})
    void proPreservesManualDimensionsAndWarnsOnlyOnAnotherFormat(String width, String height, boolean warning)
            throws Exception {
        usePaper(SILVER_FILM_PAPER, 300, "A3");
        var result = quote(manualSheet(unprintedCards(SILVER_FILM_PAPER, 300, 1000), width, height));
        assertSheet(result, width, height, "MANUAL", "2.5", "AUTOMATIC");
        assertText(result, "/production/price/status", "AVAILABLE");
        assertSra3Warning(result, warning);
        if (height.equals("650")) assertDecimalText(result, "/production/price/details/longSheetMultiplier", "2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Color Copy/Colotech", "С/к плёнка белая и прозрачная", SILVER_FILM_PAPER,
            "Пластик белый Синк", "Пластик прозрачный Кернау"})
    void proUsesSra3AutomaticallyWithEitherAutomaticOrManualInterval(String name) throws Exception {
        usePaper(name, 300, "A3");
        var body = pro(unprintedCards(name, 300, 1000));
        var automatic = quote(body);
        assertSheet(automatic, "320", "450", "AUTOMATIC", "2.5", "AUTOMATIC");
        assertSra3Warning(automatic, false);
        var manualInterval = quote(addField(body, "\"intervalMm\":\"3.125\""));
        assertSheet(manualInterval, "320", "450", "AUTOMATIC", "3.125", "MANUAL");
        assertSra3Warning(manualInterval, false);
    }

    @Test
    void proCanReturnBothWarningsAndStandardStillCannotOverrideTheSheet() throws Exception {
        usePaper("Color Copy/Colotech", 300, "A3");
        var body = CARDS.replace("Мелованная", "Color Copy/Colotech");
        problem(postJson(addField(body, "\"sheetMm\":{\"width\":\"324\",\"height\":\"487\"}")), 403, "ACCESS_DENIED");
        verifyNoInteractions(technology, tariffs, transactions);
        var result = quote(manualSheet(body, "324", "487"));
        assertSra3Warning(result, true);
        assertWidthWarning(result);
        assertBranch(result, "commercial", "30", 2, "100", "1.7", "102");
        assertBranch(result, "production", "27", 3, "120", "2.0", "120");
    }

    private static void assertSra3Warning(JsonNode result, boolean expected) {
        var warnings = StreamSupport.stream(result.at("/diagnostics").spliterator(), false)
                .filter(issue -> "SRA3_SHEET_OVERRIDE".equals(issue.path("code").asText())).toList();
        assertEquals(expected ? 1 : 0, warnings.size());
        if (expected) {
            assertText(warnings.get(0), "/level", "WARNING");
            assertText(warnings.get(0), "/stage", "TECHNOLOGY");
            assertText(warnings.get(0), "/field", "sheetMm");
            assertTrue(warnings.get(0).at("/message").asText().contains("320×450"));
        }
    }

    private static void assertSheet(JsonNode result, String width, String height, String source,
                                    String interval, String intervalSource) {
        assertText(result, "/order/sheetMm/width", width);
        assertText(result, "/order/sheetMm/height", height);
        assertText(result, "/order/sheetSource", source);
        assertText(result, "/order/intervalMm", interval);
        assertText(result, "/order/intervalSource", intervalSource);
    }

    private void usePaper(String name, int density, String format) {
        var row = paperRow(10);
        row.setName(name);
        row.setDensity(density);
        row.setFormat(format);
        row.setPriceAgency(9);
        when(paper.findAll()).thenReturn(List.of(row));
    }

    private static String unprintedCards(String name, int density, int quantity) {
        return unlaminated("50", "90").replace("Мелованная", name).replace("4+0", "0+0")
                .replace("\"expectedDensityGsm\":300", "\"expectedDensityGsm\":" + density)
                .replace("\"quantity\":60", "\"quantity\":" + quantity);
    }

    @ParameterizedTest
    @CsvSource({"90,50,487,2.5", "50,90,487,2.5", "90.00,50.0,487,2.5",
            "105,148,487,3", "148,210,487,3", "210,297,487,3", "297,420,487,3",
            "200,500,650,3", "500,200,650,3", "300,630,650,3",
            "313.5,476.5,487,3", "313.5,476.500001,650,3", "200,639.5,650,3"})
    void standardSelectsEffectiveSheetAndIntervalAtGeometricBoundaries(String width, String height,
                                                                      String sheetHeight, String interval) throws Exception {
        var result = quote(unlaminated(width, height).replace("\"quantity\":60", "\"quantity\":100"));
        assertText(result, "/order/sheetMm/width", "324");
        assertText(result, "/order/sheetMm/height", sheetHeight);
        assertText(result, "/order/intervalMm", interval);
        assertText(result, "/order/sheetSource", "AUTOMATIC");
        assertText(result, "/order/intervalSource", "AUTOMATIC");
        assertText(result, "/production/status", "PLANNED");
        assertSingleRead();
    }

    @ParameterizedTest
    @CsvSource({"400,500", "200,639.500001"})
    void automaticNoFitHasItsOwn422AndNeverReadsTariffs(String width, String height) throws Exception {
        var failure = problem(postJson(unlaminated(width, height)), 422, "INVALID_COMMAND");
        assertCodes(failure.at("/diagnostics"), "NO_AUTOMATIC_SHEET_FITS");
        assertText(failure, "/diagnostics/0/field", "product");
        verify(technology).snapshot();
        verifyNoInteractions(tariffs, transactions, paper, printing, standardFilm, agencyFilm, finishing);
    }

    @Test
    void automaticOverflowIsNotTreatedAsNoFitOrAReasonToTryTheLongSheet() throws Exception {
        var body = addField(pro(unlaminated("1e-10", "1e-10")), "\"intervalMm\":\"0\"");
        var failure = problem(postJson(body), 422, "INVALID_COMMAND");
        assertCodes(failure.at("/diagnostics"), "LAYOUT_LIMIT_EXCEEDED");
        assertFalse(failure.toString().contains("NO_AUTOMATIC_SHEET_FITS"));
        verify(technology).snapshot();
        verifyNoInteractions(tariffs);
    }

    @Test
    void automaticFitUsesThePermittedOrientationAndNeverSilentlyChangesAForcedOne() throws Exception {
        var body = pro(unlaminated("500", "200"));
        var rotated = quote(addField(body, "\"overrides\":{\"productOrientation\":\"ROTATED_90\"}"));
        assertText(rotated, "/order/sheetMm/height", "650");
        assertText(rotated, "/production/layout/productOrientation", "ROTATED_90");
        var failed = problem(postJson(addField(body, "\"overrides\":{\"productOrientation\":\"AS_GIVEN\"}")),
                422, "INVALID_COMMAND");
        assertCodes(failed.at("/diagnostics"), "NO_AUTOMATIC_SHEET_FITS");
        verify(technology, times(2)).snapshot();
        verify(tariffs).lookupForPricing(any(), any());
    }

    @Test
    void proIndependentlyResolvesManualSheetAndManualInterval() throws Exception {
        var body = unlaminated("300", "476.5");
        var manualInterval = quote(addField(pro(body), "\"intervalMm\":\"3.000001\""));
        assertText(manualInterval, "/order/sheetMm/height", "650");
        assertText(manualInterval, "/order/sheetSource", "AUTOMATIC");
        assertText(manualInterval, "/order/intervalMm", "3.000001");
        assertText(manualInterval, "/order/intervalSource", "MANUAL");

        var manualSheet = quote(manualSheet(unlaminated("90.00", "50.0"), "324", "701"));
        assertText(manualSheet, "/order/sheetMm/height", "701");
        assertText(manualSheet, "/order/sheetSource", "MANUAL");
        assertText(manualSheet, "/order/intervalMm", "2.5");
        assertText(manualSheet, "/order/intervalSource", "AUTOMATIC");

        var cannotFit = quote(manualSheet(unlaminated("200", "500"), "324", "487"));
        assertText(cannotFit, "/order/sheetMm/height", "487");
        assertText(cannotFit, "/production/status", "NO_PLAN");
        assertCodes(cannotFit.at("/production/diagnostics"), "DOES_NOT_FIT");
        verify(technology, times(3)).snapshot();
        verify(tariffs).lookupForPricing(any(), any());
        verify(tariffs, times(2)).lookupForPricing(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {50, 51})
    void automaticLongSheetRetainsQuantityPriceAndChromaIndependentSelection(int quantity) throws Exception {
        var body = unlaminated("200", "500").replace("\"quantity\":60", "\"quantity\":" + quantity)
                .replace("4+0", "0+0").replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"AGENCY\"");
        when(paper.findAll()).thenReturn(List.of(paperRow(0)));
        var result = quote(body);
        assertText(result, "/order/sheetMm/height", "650");
        assertEquals(quantity, result.at("/production/layout/requiredSheets").intValue());
        assertText(result, "/production/price/details/longSheetMultiplier", quantity == 50 ? "2" : "1.5");
        verifyNoInteractions(printing);
        assertSingleRead();
    }

    @Test
    void fittingPrimarySheetIsKeptEvenWhenRollCoveragePreventsProduction() throws Exception {
        var body = CARDS.replace("\"50\"", "\"310\"").replace("\"90\"", "\"450\"");
        var result = quote(body);
        assertText(result, "/order/sheetMm/height", "487");
        assertText(result, "/production/status", "NO_PLAN");
        assertText(result, "/commercial/status", "PLANNED");
        assertText(result, "/order/intervalMm", "3");
        assertTrue(result.at("/selection/selectedTotalRubles").isNull());
        assertSingleRead();
    }

    @Test
    void standardRejectsEvenDefaultEquivalentPhysicalOverridesBeforeReadingSources() throws Exception {
        problem(postJson(addField(CARDS, "\"sheetMm\":{\"width\":\"324\",\"height\":\"487\"}")), 403, "ACCESS_DENIED");
        problem(postJson(addField(CARDS, "\"intervalMm\":\"2.5\"")), 403, "ACCESS_DENIED");
        verifyNoInteractions(technology, tariffs);
    }

    @Test
    void printedCardsReturnBothQuotedPlansWithExactGeometryAndOneRead() throws Exception {
        var result = quote(CARDS);
        assertText(result, "/order/chroma", "4+0");
        assertText(result, "/order/sheetMm/width", "324");
        assertText(result, "/order/productMm/height", "90");
        assertBranch(result, "production", "27", 3, "120", "2.0", "120");
        assertBranch(result, "commercial", "30", 2, "100", "1.7", "102");
        assertText(result, "/production/layout/firstProductXMm", "24.5");
        assertText(result, "/production/layout/columnStepMm", "92.5");
        assertText(result, "/production/layout/productOrientation", "ROTATED_90");
        assertText(result, "/production/lamination/feedOrientation", "AS_GIVEN");
        assertText(result, "/production/lamination/coverageBand/axis", "X");
        assertText(result, "/production/lamination/coverageBand/startMm", "9.5");
        assertText(result, "/production/lamination/coverageBand/widthMm", "305");
        assertText(result, "/commercial/lamination/rollWidthMm", "330");
        assertText(result, "/commercial/lamination/coverageBand/widthMm", "324");
        assertTrue(result.at("/selection/commercialSelectable").booleanValue());
        assertTrue(result.at("/selection/productionSelectable").booleanValue());
        assertText(result, "/selection/selectedTotalRubles", "120.0");
        assertWidthWarning(result);
        assertGrams(result, "/mass/paper", "81", "CONFIRMED");
        assertGrams(result, "/mass/laminate", "74.25", "ESTIMATED");
        assertGrams(result, "/mass/total", "155.25", "ESTIMATED");
        assertSingleRead();
        verify(printing).findAll();
        verify(standardFilm).findAll();
        verify(finishing).findAll();
        verifyNoInteractions(agencyFilm);
        verify(service).calculate(any(), eq(Optional.empty()));
        assertNoInternalFields(result);
    }

    @ParameterizedTest
    @ValueSource(ints = {125, 250})
    void projectsProductionFullYieldFromOneReadWithoutReplacingTheOriginalQuote(int thickness) throws Exception {
        var film = standardFilm.findAll().get(0);
        film.setMicrons(thickness);
        clearInvocations(standardFilm);
        var result = quote(CARDS.replace("\"quantity\":60", "\"quantity\":100")
                .replace("\"thicknessMicrons\":125", "\"thicknessMicrons\":" + thickness));
        assertEquals(100, result.at("/order/quantity").intValue());
        assertBranch(result, "production", "27", 4, "180", "1.8", "180");
        assertText(result, "/selection/selectedTotalRubles", "180.0");
        assertDecimalText(result, "/mass/paper/grams", "135");
        assertText(result, "/production/lamination/rollWidthMm", "305");
        assertTrue(result.at("/commercial/fullYield").isMissingNode());
        var full = result.at("/production/fullYield");
        assertText(full, "/status", "CALCULATED");
        assertEquals(108, full.at("/quantity").intValue());
        assertEquals(8, full.at("/additionalQuantity").intValue());
        assertText(full, "/price/status", "AVAILABLE");
        assertDecimalText(full, "/price/details/finishingRubles/CUTTING", "108");
        assertDecimalText(full, "/price/details/rawTotalRubles", "188");
        assertDecimalText(full, "/price/details/pricePerProductRubles", "1.7");
        assertDecimalText(full, "/price/details/totalRubles", "183.6");
        assertGrams(full, "/mass/paper", "145.8", "CONFIRMED");
        assertGrams(full, "/mass/total", thickness == 125 ? "279.45" : "413.1", "ESTIMATED");
        assertSingleRead();
        verify(printing).findAll();
        verify(standardFilm).findAll();
        verify(finishing).findAll();
        verifyNoInteractions(agencyFilm);
    }

    @Test
    void fullYieldKeepsProSheetAndAgencyRates() throws Exception {
        var agency = new PriceOfLaminationAgency();
        agency.setId(42);
        agency.setName("Матовая рулонная");
        agency.setMicrons(125);
        agency.setCirculationUpTo1(5);
        when(agencyFilm.findAll()).thenReturn(List.of(agency));

        var result = quote(manualSheet(CARDS.replace("\"quantity\":60", "\"quantity\":100")
                .replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"AGENCY\""), "324", "487"));
        assertText(result, "/order/sheetSource", "MANUAL");
        assertText(result, "/production/layout/capacity", "27");
        assertEquals(4, result.at("/production/layout/requiredSheets").intValue());
        assertEquals(108, result.at("/production/fullYield/quantity").intValue());
        assertDecimalText(result, "/production/fullYield/price/details/laminationRubles", "20");
        assertSingleRead();
        verify(agencyFilm).findAll();
        verifyNoInteractions(standardFilm);
    }

    @Test
    void fullestOriginalOrderOmitsTheOptionalFullYieldProperty() throws Exception {
        var result = quote(CARDS.replace("\"quantity\":60", "\"quantity\":135"));
        assertTrue(result.at("/production/fullYield").isMissingNode());
        assertTrue(result.at("/commercial/fullYield").isMissingNode());
        assertSingleRead();
    }

    @Test
    void fullYieldWithMissingRateKeepsProductionTechnologyAndMass() throws Exception {
        when(finishing.findAll()).thenReturn(List.of());
        var result = quote(CARDS.replace("\"quantity\":60", "\"quantity\":100"));
        var full = result.at("/production/fullYield");
        assertText(result, "/production/status", "PLANNED");
        assertText(result, "/production/price/status", "UNAVAILABLE");
        assertText(full, "/status", "CALCULATED");
        assertEquals(108, full.at("/quantity").intValue());
        assertText(full, "/price/status", "UNAVAILABLE");
        assertText(full, "/mass/total/status", "ESTIMATED");
        assertSingleRead();
    }

    @Test
    void unprintedLaminatedCardsReturnCommercialSelectionWithoutReadingPrinting() throws Exception {
        var result = quote(CARDS.replace("4+0", "0+0").replace("\"priceBasis\":\"PRODUCTION\"", "\"priceBasis\":\"COMMERCIAL\""));
        assertText(result, "/order/chroma", "0+0");
        assertBranch(result, "production", "27", 3, "108", "1.8", "108");
        assertBranch(result, "commercial", "30", 2, "92", "1.5", "90");
        assertText(result, "/selection/requestedBasis", "COMMERCIAL");
        assertText(result, "/selection/selectedTotalRubles", "90.0");
        assertText(result, "/production/price/details/printingRubles", "0");
        assertTrue(result.at("/production/price/details/printingMinimumSheets").isEmpty());
        assertGrams(result, "/mass/total", "155.25", "ESTIMATED");
        assertWidthWarning(result);
        assertSingleRead();
        verifyNoInteractions(printing);
    }

    @Test
    void unprintedCardsWithoutFilmKeepPaperMassAndNoCommercialBranch() throws Exception {
        var result = quote(CARDS.replace("4+0", "0+0").replace(FILM, NO_FILM));
        assertBranch(result, "production", "30", 2, "80", "1.3", "78");
        assertText(result, "/commercial/status", "NOT_APPLICABLE");
        assertFalse(result.at("/selection/commercialSelectable").booleanValue());
        assertText(result, "/mass/laminate/status", "NOT_APPLICABLE");
        assertGrams(result, "/mass/total", "81", "CONFIRMED");
        assertSingleRead();
        verifyNoInteractions(printing, standardFilm, agencyFilm);
    }

    @Test
    void exposesIndependentLongSheetMultipliers() throws Exception {
        var result = quote(manualSheet(CARDS.replace("\"quantity\":60", "\"quantity\":1440"), "324", "488"));
        assertEquals(48, result.at("/commercial/layout/requiredSheets").intValue());
        assertEquals(54, result.at("/production/layout/requiredSheets").intValue());
        assertText(result, "/commercial/price/details/longSheetMultiplier", "2");
        assertText(result, "/production/price/details/longSheetMultiplier", "1.5");
        assertSingleRead();
    }

    @ParameterizedTest
    @CsvSource({"324,487,AS_GIVEN,X", "487,324,ROTATED_90,Y"})
    void projectsRollFeedAndCoverageAxisSeparatelyFromProductOrientation(String width, String height, String feed,
                                                                         String axis) throws Exception {
        var result = quote(manualSheet(CARDS, width, height));
        assertText(result, "/production/lamination/feedOrientation", feed);
        assertText(result, "/production/lamination/coverageBand/axis", axis);
        assertText(result, "/production/layout/feedOrientation", "AS_GIVEN");
        assertText(result, "/order/sheetMm/width", width);
    }

    @Test
    void referenceCommercialQuoteCannotBeSelectedWhenNoProductionRollExists() throws Exception {
        when(technology.snapshot()).thenReturn(withPhysicalRolls(List.of()));
        var result = quote(CARDS.replace("\"priceBasis\":\"PRODUCTION\"", "\"priceBasis\":\"COMMERCIAL\""));
        assertText(result, "/production/status", "NO_PLAN");
        assertTrue(result.at("/production/fullYield").isMissingNode());
        assertTrue(result.at("/commercial/fullYield").isMissingNode());
        assertCodes(result.at("/production/diagnostics"), "NO_COMPATIBLE_ROLL", "INFEASIBLE");
        assertText(result, "/commercial/price/details/totalRubles", "102.0");
        assertFalse(result.at("/selection/commercialSelectable").booleanValue());
        assertFalse(result.at("/selection/productionSelectable").booleanValue());
        assertTrue(result.at("/selection/selectedTotalRubles").isNull());
        assertGrams(result, "/mass/paper", "81", "CONFIRMED");
        assertText(result, "/mass/laminate/status", "DATA_UNAVAILABLE");
        assertWidthWarning(result);
        assertSingleRead();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "printingFailureIfRead", "commitFailure"})
    void missingAutomaticPaperSkipsAllOtherRatesAndUsesOnlyCommittedDiagnostics(String scenario) throws Exception {
        when(paper.findAll()).thenReturn(List.of());
        if (scenario.equals("printingFailureIfRead")) {
            when(printing.findAll()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
        }
        boolean failedCommit = scenario.equals("commitFailure");
        if (failedCommit) {
            doThrow(new TransactionSystemException("PRIVATE_SQL")).when(transactions).commit(transaction);
        }

        // CARDS requires printing, lamination and cutting, and fits both profiles before lamination.
        var result = problem(postJson(CARDS), 503, "CONTEXT_UNAVAILABLE");
        var codes = StreamSupport.stream(result.at("/diagnostics").spliterator(), false)
                .map(issue -> issue.path("code").asText()).toList();
        assertEquals(List.of("PAPER_PROFILE_UNAVAILABLE", failedCommit ? "RATE_READ_FAILED" : "STALE_PAPER_SELECTION"),
                codes);
        assertTrue(result.at("/production").isMissingNode());
        assertTrue(result.at("/selection").isMissingNode());
        assertSingleRead();
        verifyNoInteractions(printing, standardFilm, agencyFilm, finishing);
    }

    @ParameterizedTest
    @CsvSource({"missing,200,500", "read,200,500", "commit,200,500", "missing,50,90",
            "read,50,90", "commit,50,90"})
    void unknownAutomaticPaperProfileNeverPublishesSheetOrPrice(String failure, String width, String height)
            throws Exception {
        usePaper("Color Copy/Colotech", 300, "A3");
        switch (failure) {
            case "missing" -> when(paper.findAll()).thenReturn(List.of());
            case "read" -> when(paper.findAll()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
            case "commit" -> doThrow(new TransactionSystemException("PRIVATE_SQL")).when(transactions).commit(transaction);
        }
        // Client's ordinary-paper name cannot establish a profile for this ID.
        var result = problem(postJson(unlaminated(width, height)), 503, "CONTEXT_UNAVAILABLE");
        assertCodes(result.at("/diagnostics"), "PAPER_PROFILE_UNAVAILABLE",
                failure.equals("missing") ? "STALE_PAPER_SELECTION" : "RATE_READ_FAILED");
        assertTrue(result.at("/order").isMissingNode());
        assertTrue(result.at("/production").isMissingNode());
        assertTrue(result.at("/selection").isMissingNode());
        assertNoInternalFields(result);
        verify(technology).snapshot();
        verify(paper).findAll();
        verify(transactions).getTransaction(any());
        if (failure.equals("read")) {
            verify(transactions).rollback(transaction);
            verifyNoInteractions(printing, standardFilm, agencyFilm, finishing);
        } else {
            verify(transactions).commit(transaction);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Color Copy/Colotech", "Мелованная"})
    void confirmedProfileKeepsPlanAndMassWhenPrintingRateIsMissing(String name) throws Exception {
        usePaper(name, 300, "A3");
        when(printing.findAll()).thenReturn(List.of());
        var result = quote(unlaminated("50", "90").replace("Мелованная", name));
        assertText(result, "/order/sheetMm/height", name.equals("Мелованная") ? "487" : "450");
        assertText(result, "/production/status", "PLANNED");
        assertText(result, "/production/price/status", "UNAVAILABLE");
        assertGrams(result, "/mass/paper", "81", "CONFIRMED");
        assertSingleRead();
        verify(printing).findAll();
        verify(finishing).findAll();
        verifyNoInteractions(standardFilm, agencyFilm);
    }

    @Test
    void oversizedStaleSra3KeepsBothReasonsAndReadsOnlyPaper() throws Exception {
        usePaper("Color Copy/Colotech", 300, "A3");
        var result = problem(postJson(unlaminated("200", "500")), 422, "INVALID_COMMAND");
        assertCodes(result.at("/diagnostics"), "NO_AUTOMATIC_SHEET_FITS", "STALE_PAPER_SELECTION");
        verify(paper).findAll();
        verify(transactions).getTransaction(any());
        verify(transactions).commit(transaction);
        verifyNoInteractions(printing, standardFilm, agencyFilm, finishing);
    }

    @Test
    void unknownProfileWithManualSheetKeepsIndependentLaminationMass() throws Exception {
        when(paper.findAll()).thenReturn(List.of());
        var result = quote(manualSheet(CARDS, "324", "487"));
        assertSheet(result, "324", "487", "MANUAL", "2.5", "AUTOMATIC");
        assertText(result, "/production/status", "PLANNED");
        assertText(result, "/production/price/status", "UNAVAILABLE");
        assertTrue(result.at("/selection/selectedTotalRubles").isNull());
        assertText(result, "/mass/paper/status", "DATA_UNAVAILABLE");
        assertGrams(result, "/mass/laminate", "74.25", "ESTIMATED");
        assertCodes(result.at("/diagnostics"), "PAPER_PROFILE_UNAVAILABLE", "COMMERCIAL_ASSUMPTION");
        assertSra3Warning(result, false);
        assertSingleRead();
        verify(printing).findAll();
        verify(standardFilm).findAll();
        verify(finishing).findAll();
        verifyNoInteractions(agencyFilm);
    }

    @Test
    void missingProductionTierDoesNotSubstituteTheAvailableCommercialPrice() throws Exception {
        var limited = new PriceOfLamination();
        limited.setId(90);
        limited.setName("Матовая рулонная");
        limited.setMicrons(125);
        limited.setCirculationUpTo10(6);
        limited.setCirculationUpTo25(-1);
        when(standardFilm.findAll()).thenReturn(List.of(limited));
        var result = quote(CARDS.replace("\"quantity\":60", "\"quantity\":700"));
        assertText(result, "/production/price/status", "UNAVAILABLE");
        assertCodes(result.at("/production/price/diagnostics"), "INVALID_RATE", "DATA_UNAVAILABLE");
        assertText(result, "/production/price/diagnostics/0/parameters/TIER_MINIMUM_SHEETS", "25");
        assertTrue(result.at("/selection/commercialSelectable").booleanValue());
        assertFalse(result.at("/selection/productionSelectable").booleanValue());
        assertTrue(result.at("/selection/selectedTotalRubles").isNull());
        assertWidthWarning(result);
        assertNoInternalFields(result);
    }

    @Test
    void missingPrintTariffPreservesConfirmedPaperAndGeometry() throws Exception {
        when(printing.findAll()).thenReturn(List.of());
        var missing = quote(CARDS);
        assertCodes(missing.at("/production/price/diagnostics"), "MISSING_RATE", "DATA_UNAVAILABLE");
        assertGrams(missing, "/mass/paper", "81", "CONFIRMED");
        assertText(missing, "/production/status", "PLANNED");
    }

    @ParameterizedTest
    @CsvSource({"silk-feel,Рулонная Silk Feel,28", "silk-feel-ultra-bond,Рулонная Silk Feel Ultra Bond,42",
            "holographic,Рулонная голографическая,28"})
    void specialFilmUsesExactTariffInBothPriceLists(String key, String name, int thickness) throws Exception {
        when(standardFilm.findAll()).thenReturn(List.of(filmRow(31, name, thickness, 17)));
        var agency = new PriceOfLaminationAgency();
        agency.setId(42);
        agency.setName(name);
        agency.setMicrons(thickness);
        agency.setCirculationUpTo1(13);
        when(agencyFilm.findAll()).thenReturn(List.of(agency));

        var command = specialFilmCards(key, thickness);
        var standard = quote(command);
        var agent = quote(command.replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"AGENCY\""));
        assertSpecialFilmPlan(standard);
        assertSpecialFilmPlan(agent);
        assertDecimalText(standard, "/production/price/details/laminationRubles", "34");
        assertDecimalText(agent, "/production/price/details/laminationRubles", "26");
        verify(standardFilm).findAll();
        verify(agencyFilm).findAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingOrConflictingSpecialTariffKeepsPlanWithoutSubstitution(boolean conflicting) throws Exception {
        var rows = new ArrayList<>(List.of(filmRow(31, "Матовая рулонная", 28, 17),
                filmRow(32, "Рулонная голографическая", 28, 23),
                filmRow(33, "Рулонная Silk Feel", 42, 29),
                filmRow(34, "Рулонная Silk Feel ", 28, 31)));
        if (conflicting) {
            rows.add(filmRow(35, "Рулонная Silk Feel", 28, 37));
            rows.add(filmRow(36, "Рулонная Silk Feel", 28, 41));
        }
        when(standardFilm.findAll()).thenReturn(rows);

        var result = quote(specialFilmCards("silk-feel", 28));
        assertSpecialFilmPlan(result);
        assertText(result, "/production/price/status", "UNAVAILABLE");
        assertCodes(result.at("/production/price/diagnostics"),
                conflicting ? "AMBIGUOUS_RATE" : "MISSING_RATE", "DATA_UNAVAILABLE");
        assertTrue(result.at("/selection/selectedTotalRubles").isNull());
        assertGrams(result, "/mass/paper", "81", "CONFIRMED");
        assertGrams(result, "/mass/laminate", "16.632", "ESTIMATED");
    }

    private static String specialFilmCards(String key, int thickness) {
        return CARDS.replace(FILM, """
                {"kind":"SPECIAL","materialKey":"%s","thicknessMicrons":%d}""".formatted(key, thickness));
    }

    private static void assertSpecialFilmPlan(JsonNode result) {
        assertText(result, "/production/status", "PLANNED");
        assertText(result, "/production/lamination/rollWidthMm", "330");
        assertText(result, "/commercial/status", "NOT_APPLICABLE");
    }

    private static PriceOfLamination filmRow(int id, String name, int thickness, int rate) {
        var row = new PriceOfLamination();
        row.setId(id);
        row.setName(name);
        row.setMicrons(thickness);
        row.setCirculationUpTo1(rate);
        return row;
    }

    @Test
    void stalePaperIsMachineReadableAndClientDensityDoesNotConfirmMass() throws Exception {
        var result = quote(CARDS.replace("\"expectedDensityGsm\":300", "\"expectedDensityGsm\":299"));
        assertCodes(result.at("/production/price/diagnostics"), "STALE_PAPER_SELECTION");
        assertText(result, "/mass/paper/status", "DATA_UNAVAILABLE");
        assertGrams(result, "/mass/laminate", "74.25", "ESTIMATED");
        assertNoInternalFields(result);
    }

    @Test
    void unreadTariffAndInvalidPhysicalGridKeepTypedFailuresInAnHttp200Response() throws Exception {
        var issue = new CalculationIssue(CalculationIssue.Code.RATE_SOURCE_NOT_LOADED,
                Optional.of("chroma"), Map.of());
        var unavailable = new TariffLookup.Unavailable(new Pricing.DataUnavailable(List.of(issue),
                Optional.empty(), Optional.empty()), Optional.empty());
        doReturn(unavailable).when(tariffs).lookupForPricing(any());
        doReturn(unavailable).when(tariffs).lookupForPricing(any(), any());
        var rejected = problem(postJson(CARDS), 503, "CONTEXT_UNAVAILABLE");
        assertCodes(rejected.at("/diagnostics"), "PAPER_PROFILE_UNAVAILABLE", "RATE_SOURCE_NOT_LOADED");
        JsonNode result;
        result = quote(addField(manualSheet(CARDS.replace(FILM, NO_FILM).replace("\"50\"", "\"1e-10\"")
                .replace("\"90\"", "\"1e-10\""), "324", "487"), "\"intervalMm\":\"0\""));
        assertCodes(result.at("/production/diagnostics"), "LAYOUT_LIMIT_EXCEEDED", "INVALID_INPUT");
        assertCodes(result.at("/diagnostics"), "RATE_SOURCE_NOT_LOADED");
        assertText(result, "/production/status", "NO_PLAN");
    }

    @Test
    void responseMapperPreservesPaperAndPriceWhenTrustedLaminateDensityIsInvalid() throws Exception {
        var rolls = approved.rollCatalog().orElseThrow().stream().map(roll -> {
            var material = roll.material();
            if (material.surface() != LaminateSpecification.Surface.MATTE || material.roll().thicknessMicrons() != 125) {
                return roll;
            }
            var invalid = new LaminateSpecification.ArealDensity(BigDecimal.ZERO, "synthetic",
                    LaminateSpecification.DensityStatus.CONFIRMED);
            var revised = new LaminateSpecification(material.roll(), material.manufacturer(), material.supplier(),
                    material.nameOrArticle(), material.lengthMetres(), material.surface(), Optional.of(invalid));
            return new ProductionPlanner.AvailableRoll(revised, roll.priority());
        }).toList();
        when(technology.snapshot()).thenReturn(withPhysicalRolls(rolls));
        var request = new CalculationRequestReader().read(new ByteArrayInputStream(CARDS.getBytes(StandardCharsets.UTF_8)),
                -1, "application/json", null);
        var command = new CalculationRequestMapper().map(request);
        var application = assertInstanceOf(CalculateOrderResult.Calculated.class, service.calculate(command, Optional.empty()));
        var dto = new CalculationResponseMapper().map(application);
        assertEquals(CalculationResponseDto.PriceStatus.AVAILABLE, dto.production().price().status());
        assertEquals(CalculationResponseDto.MassStatus.CONFIRMED, dto.mass().paper().status());
        assertEquals(0, new BigDecimal(dto.mass().paper().grams()).compareTo(new BigDecimal("81")));
        assertEquals(CalculationResponseDto.MassStatus.INVALID_INPUT, dto.mass().laminate().status());
        assertEquals(CalculationResponseDto.MassStatus.INVALID_INPUT, dto.mass().total().status());
        assertNull(dto.mass().total().grams());
        assertEquals("mass.laminate", dto.mass().diagnostics().get(0).field());
    }

    @Test
    void serializesTheExactCapacityOfAnExtremeCoreGridThroughActualHttp() throws Exception {
        var body = addField(manualSheet(CARDS.replace(FILM, NO_FILM).replace("4+0", "0+0")
                .replace("\"50\"", "\"0.000001\"").replace("\"90\"", "\"0.000001\"")
                .replace("\"quantity\":60", "\"quantity\":1").replace("\"CUTTING\":1", ""),
                "107.500001", "107.500001"), "\"intervalMm\":\"0\"");
        var result = quote(body);
        assertText(result, "/production/layout/capacity", "10000000200000001");
        assertEquals(100_000_001, result.at("/production/layout/rows").intValue());
        assertEquals(100_000_001, result.at("/production/layout/columns").intValue());
        assertEquals(1, result.at("/production/layout/requiredSheets").intValue());
        assertText(result, "/production/price/status", "AVAILABLE");
        var full = result.at("/production/fullYield");
        assertText(full, "/status", "UNAVAILABLE");
        assertTrue(full.at("/quantity").isMissingNode());
        assertTrue(full.at("/price").isMissingNode());
        assertText(full, "/diagnostics/0/code", "FULL_YIELD_QUANTITY_LIMIT_EXCEEDED");
        assertText(full, "/diagnostics/0/parameters/LIMIT", "2147483647");
        assertTrue(result.toString().length() < 5000);
    }

    @Test
    void zeroRateKeepsPrintingTierAndIsAnAvailablePrice() throws Exception {
        when(paper.findAll()).thenReturn(List.of(paperRow(0)));
        when(printing.findAll()).thenReturn(List.of(colorRow(0)));
        var result = quote(CARDS.replace(FILM, NO_FILM).replace("\"CUTTING\":1", ""));
        assertText(result, "/production/price/status", "AVAILABLE");
        assertText(result, "/selection/selectedTotalRubles", "0.0");
        assertText(result, "/production/price/details/printingRubles", "0");
        assertEquals(1, result.at("/production/price/details/printingMinimumSheets/COLOR").intValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"4+0", "4+4", "4+1", "1+0", "1+1", "0+0"})
    void returnsTheAcceptedChromaCode(String chroma) throws Exception {
        assertText(quote(CARDS.replace("4+0", chroma)), "/order/chroma", chroma);
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,STANDARD", "STANDARD,AGENCY", "PRO,STANDARD", "PRO,AGENCY"})
    void usesServerPrincipalAndAcceptsEachModeAndPriceList(String mode, String list) throws Exception {
        Principal principal = () -> "server actor";
        var body = CARDS.replace(FILM, NO_FILM).replace("\"mode\":\"STANDARD\"", "\"mode\":\"" + mode + "\"")
                .replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"" + list + "\"");
        mvc.perform(postJson(body).principal(principal).header("X-User", "client impostor"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.selection.productionSelectable").value(true));
        verify(service).calculate(any(), eq(Optional.of(principal)));
        assertSingleRead();
    }

    @ParameterizedTest
    @CsvSource({"PRO_MODE,rollWidthMm,\"305\"", "MANUAL_ROLL_WIDTH,rollWidthMm,\"305\"",
            "FORCED_PRODUCT_ORIENTATION,productOrientation,\"AS_GIVEN\"",
            "MANUAL_LONG_SHEET_MULTIPLIER,longSheetMultiplier,\"1\""})
    void standardAndReplaceablePolicyRejectOverridesBeforeAnySnapshot(String action, String field,
                                                                       String value) throws Exception {
        String body = addField(CARDS, "\"overrides\":{\"" + field + "\":" + value + "}");
        problem(postJson(body), 403, "ACCESS_DENIED");
        doReturn(false).when(policy).permits(any(), eq(CalculatorAccessPolicy.Action.valueOf(action)));
        problem(postJson(body.replace("\"mode\":\"STANDARD\"", "\"mode\":\"PRO\"")), 403, "ACCESS_DENIED");
        verifyNoInteractions(technology, tariffs);
    }

    @Test
    void isolatesInvalidApplicationInputMissingContextAndUnexpectedServerFailure() throws Exception {
        var invalid = problem(postJson(CARDS.replace("\"quantity\":60", "\"quantity\":0")), 422, "INVALID_COMMAND");
        assertCodes(invalid.at("/diagnostics"), "INVALID_VALUE");
        assertText(invalid, "/diagnostics/0/field", "quantity");
        when(technology.snapshot()).thenReturn(null);
        var unavailable = problem(postJson(CARDS), 503, "CONTEXT_UNAVAILABLE");
        assertCodes(unavailable.at("/diagnostics"), "MISSING_SETTING");
        doThrow(new IllegalStateException("PRIVATE_SQL")).when(service).calculate(any(), any());
        var server = problem(postJson(CARDS), 500, "INTERNAL_ERROR");
        assertNoInternalFields(server);
        verifyNoInteractions(tariffs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "PUT", "DELETE", "PATCH"})
    void rejectsUnsupportedMethods(String method) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), PATH)).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(service);
    }

    @Test
    void rejectsUnsupportedAndRepeatedHeadersBeforeService() throws Exception {
        problem(post(PATH).content(CARDS).contentType("text/plain"), 415, "UNSUPPORTED_MEDIA_TYPE");
        problem(post(PATH).content(CARDS).header(HttpHeaders.CONTENT_TYPE, "application/json", "text/plain"),
                415, "UNSUPPORTED_MEDIA_TYPE");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_ENCODING, "identity", "gzip"),
                415, "UNSUPPORTED_CONTENT_ENCODING");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_ENCODING, "identity, gzip"),
                415, "UNSUPPORTED_CONTENT_ENCODING");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_LENGTH, "1", "2"), 400, "INVALID_REQUEST");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_LENGTH, "1, 2"), 400, "INVALID_REQUEST");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_LENGTH, "\r1"), 400, "INVALID_REQUEST");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_LENGTH, "1").header(HttpHeaders.TRANSFER_ENCODING, "chunked"),
                400, "INVALID_REQUEST");
        verifyNoInteractions(service);
    }

    @Test
    void checksActualByteSizeAndDeclaredLengthIndependently() throws Exception {
        int padding = 16_384 - CARDS.getBytes(StandardCharsets.UTF_8).length;
        String atLimit = CARDS + " ".repeat(padding);
        problem(postJson(atLimit + " "), 413, "PAYLOAD_TOO_LARGE");
        problem(postJson(atLimit + " ").header(HttpHeaders.CONTENT_LENGTH, "1"), 413, "PAYLOAD_TOO_LARGE");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_LENGTH, "16385"), 413, "PAYLOAD_TOO_LARGE");
        problem(postJson(CARDS).header(HttpHeaders.CONTENT_LENGTH, "92233720368547758080"), 413, "PAYLOAD_TOO_LARGE");
        verifyNoInteractions(service);
        mvc.perform(postJson(atLimit).header(HttpHeaders.CONTENT_LENGTH, "16384")
                .header(HttpHeaders.CONTENT_ENCODING, "identity")).andExpect(status().isOk());
        verify(service).calculate(any(), any());
    }

    @Test
    void malformedJsonAndOverLimitNumbersNeverReachService() throws Exception {
        problem(postJson(addField(CARDS, "\"quantity\":1")), 400, "INVALID_JSON");
        problem(postJson(CARDS + "{}"), 400, "INVALID_JSON");
        problem(postJson(addField(CARDS, "\"principal\":{\"roles\":[\"ADMIN\"]}")), 400, "INVALID_REQUEST");
        problem(postJson(addField(CARDS, "\"tariffSnapshot\":{}")), 400, "INVALID_REQUEST");
        problem(postJson(addField(CARDS, "\"intervalMm\":\"1e65\"")), 400, "JSON_LIMIT_EXCEEDED");
        verifyNoInteractions(service);
    }

    private static CalculatorTechnologySnapshot withPhysicalRolls(List<ProductionPlanner.AvailableRoll> rolls) {
        return new CalculatorTechnologySnapshot(approved.compatibilityProfile(), approved.defaultSheet(), approved.longSheet(),
                approved.standardCutIntervalMm(), approved.businessCardCutIntervalMm(), approved.nominalBleedMm(),
                approved.feedPolicy(), Optional.of(rolls), approved.specialWidths(), approved.longSheetProfile(),
                approved.specialFilmTariffNames(), approved.specialFilmDisplayNames());
    }

    private void assertSingleRead() {
        verify(service).calculate(any(), any());
        verify(technology).snapshot();
        assertEquals(1, mockingDetails(tariffs).getInvocations().size());
        verify(paper).findAll();
        verify(transactions).getTransaction(any());
        verify(transactions).commit(transaction);
        verifyNoMoreInteractions(technology, paper, transactions);
    }

    private JsonNode quote(String body) throws Exception {
        byte[] response = mvc.perform(postJson(body)).andExpect(status().isOk())
                .andExpect(content().contentType("application/json")).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    private JsonNode problem(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        byte[] response = mvc.perform(request).andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status)).andExpect(jsonPath("$.code").value(code))
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    private static MockHttpServletRequestBuilder postJson(String body) {
        return post(PATH).contentType("application/json; charset=UTF-8").content(body.getBytes(StandardCharsets.UTF_8));
    }

    private static String unlaminated(String width, String height) {
        return CARDS.replace(FILM, NO_FILM).replace(
                "\"productMm\":{\"width\":\"50\",\"height\":\"90\"}",
                "\"productMm\":{\"width\":\"%s\",\"height\":\"%s\"}".formatted(width, height));
    }

    private static String pro(String body) {
        return body.replace("\"mode\":\"STANDARD\"", "\"mode\":\"PRO\"");
    }

    private static String manualSheet(String body, String width, String height) {
        return addField(pro(body),
                "\"sheetMm\":{\"width\":\"" + width + "\",\"height\":\"" + height + "\"}");
    }

    private static String addField(String json, String field) {
        return json.substring(0, json.lastIndexOf('}')) + "," + field + "}";
    }

    private static void assertBranch(JsonNode result, String branch, String capacity, int sheets,
                                     String raw, String unitPrice, String total) {
        String path = "/" + branch;
        assertText(result, path + "/status", "PLANNED");
        assertText(result, path + "/layout/capacity", capacity);
        assertEquals(sheets, result.at(path + "/layout/requiredSheets").intValue());
        assertDecimalText(result, path + "/price/details/rawTotalRubles", raw);
        assertDecimalText(result, path + "/price/details/pricePerProductRubles", unitPrice);
        assertDecimalText(result, path + "/price/details/totalRubles", total);
    }

    private static void assertText(JsonNode json, String path, String value) {
        assertEquals(value, json.at(path).textValue(), () -> path + " in " + json);
    }

    private static void assertDecimalText(JsonNode json, String path, String value) {
        String number = json.at(path).textValue();
        assertNotNull(number, path);
        assertFalse(number.contains("E"), path);
        assertEquals(0, new BigDecimal(value).compareTo(new BigDecimal(number)), path);
    }

    private static void assertGrams(JsonNode json, String path, String grams, String status) {
        assertText(json, path + "/status", status);
        assertDecimalText(json, path + "/grams", grams);
    }

    private static void assertCodes(JsonNode diagnostics, String... codes) {
        var actual = StreamSupport.stream(diagnostics.spliterator(), false).map(issue -> issue.get("code").textValue()).toList();
        for (String code : codes) {
            assertTrue(actual.contains(code), () -> code + " in " + diagnostics);
        }
    }

    private static void assertWidthWarning(JsonNode result) {
        var index = new ArrayList<JsonNode>();
        result.at("/diagnostics").forEach(index::add);
        var warning = index.stream().filter(issue -> "COMMERCIAL_ASSUMPTION".equals(issue.path("code").textValue()))
                .findFirst().orElseThrow();
        assertText(warning, "/parameters/ASSUMED_WIDTH_MM", "330");
        assertText(warning, "/parameters/ACTUAL_WIDTH_MM", "305");
    }

    private static void assertNoInternalFields(JsonNode result) {
        String wire = result.toString();
        for (String secret : List.of("PRIVATE_SQL", "stackTrace", "rowKey", "candidateKey", "rateKey", "PlanApproval",
                "tariffSnapshot", "productionMaterial", "paper_prices:8", "Матовая рулонная", "exception")) {
            assertFalse(wire.contains(secret), secret);
        }
    }

    private static PaperPrices paperRow(int rate) {
        var row = new PaperPrices();
        row.setId(8);
        row.setName("Мелованная");
        row.setDensity(300);
        row.setFormat("SRA3");
        row.setPrice(rate);
        row.setPriceAgency(rate);
        return row;
    }

    private static PriceOfPrinting colorRow(int rate) {
        var row = new PriceOfPrinting();
        row.setId(9);
        row.setChroma("4+0");
        row.setCirculationUpTo1(rate);
        row.setCirculationUpTo30(rate);
        row.setCirculationUpTo50(rate);
        row.setCirculationUpTo1000(rate);
        return row;
    }

    private static PriceOfPrinting monoRow(int rate) {
        var row = colorRow(rate);
        row.setId(10);
        row.setChroma("1+0");
        return row;
    }
}
