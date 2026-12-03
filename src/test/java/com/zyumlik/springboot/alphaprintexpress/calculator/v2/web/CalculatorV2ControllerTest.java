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
              "sheetMm":{"width":"324","height":"487"},
              "productMm":{"width":"50","height":"90"},
              "quantity":60,
              "intervalMm":"2.5",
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
        var result = quote(CARDS.replace("\"487\"", "\"488\"").replace("\"quantity\":60", "\"quantity\":1440"));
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
        var result = quote(CARDS.replace("\"width\":\"324\",\"height\":\"487\"",
                "\"width\":\"" + width + "\",\"height\":\"" + height + "\""));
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
    @ValueSource(booleans = {false, true})
    void tariffReadOrCommitFailureKeepsPlansFilmMassAndDiagnostic(boolean failedCommit) throws Exception {
        if (failedCommit) {
            doThrow(new TransactionSystemException("PRIVATE_SQL")).when(transactions).commit(transaction);
        } else {
            when(printing.findAll()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
        }
        var result = quote(CARDS);
        assertText(result, "/production/layout/capacity", "27");
        assertText(result, "/production/price/status", "UNAVAILABLE");
        assertCodes(result.at("/production/price/diagnostics"), "RATE_READ_FAILED", "DATA_UNAVAILABLE");
        assertText(result, "/mass/paper/status", "DATA_UNAVAILABLE");
        assertGrams(result, "/mass/laminate", "74.25", "ESTIMATED");
        assertText(result, "/mass/total/status", "DATA_UNAVAILABLE");
        assertTrue(result.at("/selection/selectedTotalRubles").isNull());
        assertWidthWarning(result);
        assertNoInternalFields(result);
        verify(technology).snapshot();
        verify(tariffs).lookupForPricing(any());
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
    void missingTariffAndUnknownSpecialAliasPreserveConfirmedPaperAndGeometry() throws Exception {
        when(printing.findAll()).thenReturn(List.of());
        var missing = quote(CARDS);
        assertCodes(missing.at("/production/price/diagnostics"), "MISSING_RATE", "DATA_UNAVAILABLE");
        assertGrams(missing, "/mass/paper", "81", "CONFIRMED");
        var special = quote(CARDS.replace(FILM, "{\"kind\":\"SPECIAL\",\"materialKey\":\"silk-feel\",\"thicknessMicrons\":28}"));
        assertText(special, "/production/status", "PLANNED");
        assertCodes(special.at("/production/price/diagnostics"), "MISSING_SETTING", "MISSING_RATE");
        assertGrams(special, "/mass/laminate", "16.632", "ESTIMATED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stalePaperIsMachineReadableAndClientDensityDoesNotConfirmMass(boolean removed) throws Exception {
        String body = removed ? CARDS.replace("paper_prices:8", "paper_prices:9")
                : CARDS.replace("\"expectedDensityGsm\":300", "\"expectedDensityGsm\":299");
        var result = quote(body);
        assertCodes(result.at("/production/price/diagnostics"), "STALE_PAPER_SELECTION");
        assertText(result, "/mass/paper/status", "DATA_UNAVAILABLE");
        assertGrams(result, "/mass/laminate", "74.25", "ESTIMATED");
        assertNoInternalFields(result);
    }

    @Test
    void unreadTariffAndInvalidPhysicalGridKeepTypedFailuresInAnHttp200Response() throws Exception {
        var issue = new CalculationIssue(CalculationIssue.Code.RATE_SOURCE_NOT_LOADED,
                Optional.of("chroma"), Map.of());
        doReturn(new TariffLookup.Unavailable(new Pricing.DataUnavailable(List.of(issue),
                Optional.empty(), Optional.empty()), Optional.empty())).when(tariffs).lookupForPricing(any());
        var result = quote(CARDS);
        assertCodes(result.at("/production/price/diagnostics"), "RATE_SOURCE_NOT_LOADED");
        result = quote(CARDS.replace(FILM, NO_FILM).replace("\"50\"", "\"1e-10\"")
                .replace("\"90\"", "\"1e-10\"").replace("\"2.5\"", "\"0\""));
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
        var dto = new CalculationResponseMapper().map(application.result());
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
        var body = CARDS.replace(FILM, NO_FILM).replace("4+0", "0+0").replace("\"324\"", "\"107.500001\"")
                .replace("\"487\"", "\"107.500001\"").replace("\"50\"", "\"0.000001\"")
                .replace("\"90\"", "\"0.000001\"").replace("\"quantity\":60", "\"quantity\":1")
                .replace("\"2.5\"", "\"0\"").replace("\"CUTTING\":1", "");
        var result = quote(body);
        assertText(result, "/production/layout/capacity", "10000000200000001");
        assertEquals(100_000_001, result.at("/production/layout/rows").intValue());
        assertEquals(100_000_001, result.at("/production/layout/columns").intValue());
        assertEquals(1, result.at("/production/layout/requiredSheets").intValue());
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
        problem(postJson(CARDS.replace("\"2.5\"", "\"1e65\"")), 400, "JSON_LIMIT_EXCEEDED");
        verifyNoInteractions(service);
    }

    private static CalculatorTechnologySnapshot withPhysicalRolls(List<ProductionPlanner.AvailableRoll> rolls) {
        return new CalculatorTechnologySnapshot(approved.compatibilityProfile(), approved.defaultSheet(),
                approved.standardCutIntervalMm(), approved.businessCardCutIntervalMm(), approved.nominalBleedMm(),
                approved.feedPolicy(), Optional.of(rolls), approved.specialWidths(), approved.longSheetProfile(),
                approved.specialFilmTariffNames());
    }

    private void assertSingleRead() {
        verify(service).calculate(any(), any());
        verify(technology).snapshot();
        verify(tariffs).lookupForPricing(any());
        verify(paper).findAll();
        verify(transactions).getTransaction(any());
        verify(transactions).commit(transaction);
        verifyNoMoreInteractions(technology, tariffs, paper, transactions);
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
