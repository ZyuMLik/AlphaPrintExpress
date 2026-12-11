package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.TestAccounts;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorOrderService;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.config.CalculatorTechnologyConfiguration;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.data.LegacyPaperPositionSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.data.LegacyTariffSource;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.SessionContextController;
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
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import javax.sql.DataSource;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy.Action.AGENCY_PRICE_LIST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {CalculatorV2PageController.class, CalculatorReferenceController.class,
        CalculatorV2Controller.class, SessionContextController.class}, properties = {
        "APE_REMEMBER_ME_KEY=synthetic-calculator-v2-key",
        "ape.papers.write-mode=legacy",
        "spring.config.location=optional:classpath:/isolated-tests/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
})
@Import({SecurityConfig.class, CalculatorTechnologyConfiguration.class, CalculatorOrderService.class,
        LegacyTariffSource.class, LegacyPaperPositionSource.class, CalculatorV2SecurityTest.ReplaceablePolicy.class})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class CalculatorV2SecurityTest {
    private static final String PAGE = "/calculator/v2";
    private static final String CAPS = "/api/calculator/v2/capabilities";
    private static final String PAPER = "/api/calculator/v2/paper-positions";
    private static final String CALCULATE = "/api/calculator/v2/calculate";
    private static final String CONTEXT = "/api/session-context";
    private static final String ERROR_HEADER = "X-APE-Request-Error";
    private static final String CARDS = """
            {
              "productMm":{"width":"50","height":"90"},
              "quantity":60,
              "paper":{"positionKey":"paper_prices:8","expectedDensityGsm":300},
              "chroma":"4+0",
              "lamination":{"kind":"ORDINARY","surface":"MATTE","thicknessMicrons":125},
              "operations":{"CUTTING":1},
              "priceList":"STANDARD",
              "mode":"STANDARD",
              "priceBasis":"PRODUCTION"
            }
            """;
    private static final String WITHOUT_FILM = CARDS.replace(
            "{\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":125}", "{\"kind\":\"NONE\"}");
    private static CalculatorTechnologySnapshot approved;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired ApplicationContext context;
    @MockitoSpyBean CalculatorOrderService service;
    @MockitoSpyBean(name = "observedPolicy") CalculatorAccessPolicy policy;
    @MockitoBean(name = "configuredCalculatorTechnology") CalculatorTechnologySource technology;
    @MockitoBean UserRepository users;
    @MockitoBean PlatformTransactionManager transactions;
    @MockitoBean PaperPricesRepository papers;
    @MockitoBean PriceOfPrintingRepository printing;
    @MockitoBean PriceOfLaminationRepository film;
    @MockitoBean PriceOfLaminationAgencyRepository agencyFilm;
    @MockitoBean PostPrintingProcessingRepository finishing;

    @TestConfiguration(proxyBeanMethods = false)
    static class ReplaceablePolicy {
        @Bean
        @Primary
        CalculatorAccessPolicy observedPolicy(@Qualifier("publicCalculatorAccessPolicy") CalculatorAccessPolicy defaults) {
            return new CalculatorAccessPolicy() {
                @Override
                public boolean permits(Optional<Principal> principal, Action action) {
                    return defaults.permits(principal, action);
                }
            };
        }
    }

    @BeforeAll
    static void approvedSettings() {
        new ApplicationContextRunner().withUserConfiguration(CalculatorTechnologyConfiguration.class)
                .run(context -> approved = context.getBean(CalculatorTechnologySource.class).snapshot());
    }

    @BeforeEach
    void syntheticSources() {
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
        assertThat(context.getBeansOfType(EntityManagerFactory.class)).isEmpty();
        when(technology.snapshot()).thenReturn(approved);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var paper = new PaperPrices();
        paper.setId(8);
        paper.setName("Мелованная");
        paper.setDensity(300);
        paper.setPrice(10);
        paper.setPriceAgency(9);
        when(papers.findAll()).thenReturn(List.of(paper));

        var catalogRow = mock(PaperPricesRepository.CatalogRow.class);
        when(catalogRow.getId()).thenReturn(8);
        when(catalogRow.getName()).thenReturn("Мелованная");
        when(catalogRow.getDensityGsm()).thenReturn(300);
        when(catalogRow.getHistoricalFormatLabel()).thenReturn("SRA3");
        when(papers.findCatalogRows()).thenReturn(List.of(catalogRow));

        var color = new PriceOfPrinting();
        color.setId(9);
        color.setChroma("4+0");
        color.setCirculationUpTo1(4);
        color.setCirculationUpTo30(4);
        color.setCirculationUpTo50(4);
        color.setCirculationUpTo1000(4);
        when(printing.findAll()).thenReturn(List.of(color));

        var matte = new PriceOfLamination();
        matte.setId(11);
        matte.setName("Матовая рулонная");
        matte.setMicrons(125);
        matte.setCirculationUpTo1(6);
        matte.setCirculationUpTo10(6);
        matte.setCirculationUpTo25(6);
        matte.setCirculationUpTo50(6);
        when(film.findAll()).thenReturn(List.of(matte));

        var cut = new PostPrintingProcessing();
        cut.setId(12);
        cut.setName("Резка");
        cut.setServiceType("за изделие");
        cut.setPrice(1);
        when(finishing.findAll()).thenReturn(List.of(cut));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicGetAndHeadRenderAndReadThroughTheRealChain(boolean authenticated) throws Exception {
        var session = authenticated ? login() : new MockHttpSession();
        var page = mvc.perform(get(PAGE).session(session)).andExpect(status().isOk())
                .andExpect(view().name("calculator/calculator-v2"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().string(containsString("<h1>Калькулятор 2.0</h1>")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("name=\"_csrf_header\"")))
                .andExpect(content().string(containsString("src=\"/img/papers-v2/ape-logo.svg\"")))
                .andExpect(content().string(containsString("href=\"/css/calculator/calculator-v2.css\"")))
                .andReturn();
        String html = page.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("class=\"calculator-v2-page\" data-theme=\"base\"", "class=\"pv2-app\"",
                        "href=\"/css/papers-v2.css\"", "href=\"/css/seasonal-winter.css\"",
                        "src=\"/js/papers-v2/seasonal-winter.js\"")
                .containsSubsequence("href=\"/calculator/v2\" aria-current=\"page\"",
                        "href=\"/calculatorPrices\"", "href=\"/calculatorCutting\"", "href=\"/plotterCircles\"",
                        "href=\"/calculatorPricesBrochures\"")
                .doesNotContain("href=\"/adminPanel\"", "href=\"/papers\" aria-current=\"page\"",
                        "/css/bootstrap.css", "id=\"stockScroll\"", "class=\"pv2-fact\"");
        if (authenticated) {
            assertThat(html).contains("calculator-user", "action=\"/logout\"").doesNotContain("href=\"/login\"");
        } else {
            assertThat(html).contains("href=\"/login\"", "href=\"/addUser\"").doesNotContain("action=\"/logout\"");
        }
        verifyNoInteractions(service, technology, transactions, papers);
        mvc.perform(get(CAPS).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.modes[*].mode", hasItems("STANDARD", "PRO")))
                .andExpect(jsonPath("$.defaults.longSheetMm.height").value("650"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        verify(technology).snapshot();
        verifyNoInteractions(transactions, papers, printing, film, agencyFilm, finishing);
        mvc.perform(get(PAPER).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.materials[0].densities[0].positions[0].positionKey").value("paper_prices:8"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        verify(papers).findCatalogRows();
        verifyNoMoreInteractions(papers);
        for (String path : List.of(PAGE, CAPS, PAPER)) {
            mvc.perform(head(path).session(session)).andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        }
        verifyNoInteractions(service);
    }

    @Test
    void standardLayoutStartsWithoutAQuoteOrTechnologyCatalog() throws Exception {
        var response = mvc.perform(get(PAGE)).andExpect(status().isOk()).andReturn().getResponse();
        var html = response.getContentAsString(StandardCharsets.UTF_8);
        var proSheetField = " data-pro-field=\"sheetMm\"";
        var proIntervalField = " data-pro-field=\"intervalMm\"";
        assertThat(html).containsSubsequence("Изделие", "Бумага", "Рассчитать", "Ламинация", "Постпечатка", "Результат")
                .contains("type=\"submit\" disabled", "value=\"POUCH\" disabled", "cv2-paper-popover",
                        "cv2-paper-densities", "cv2-film-thickness", "cv2-stepper", "Заказ ещё не рассчитан.", "cv2-chroma",
                        "data-paper-url=\"/api/calculator/v2/paper-positions\"",
                        "data-capabilities-url=\"/api/calculator/v2/capabilities\"",
                        "src=\"/js/calculator/v2/setup.mjs\"",
                        proSheetField, proIntervalField,
                        "Стоимость заказа\">—</output>", "Масса тиража, г\">—</output>",
                        "Раскладка изделий", "Детализация стоимости", "Для клиента", "Для производства")
                .doesNotContain("102 ₽", "120 ₽", "155,25 г", "Меловка TITAN", "Демо:")
                .doesNotContainPattern("<input\\b(?=[^>]*\\sdata-pro-input\\b)[^>]*\\svalue\\s*=\\s*(?:\"[^\"]+\"|'[^']+'|[^\\s\"'>]+)");
        assertThat(html.replace(proSheetField, "").replace(proIntervalField, ""))
                .doesNotContain("sheetMm", "intervalMm");
        mvc.perform(get("/css/calculator/calculator-v2.css")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/css"));
        for (String file : List.of("setup", "references", "paper-picker", "capabilities", "standard-form", "standard-order")) {
            mvc.perform(get("/js/calculator/v2/" + file + ".mjs")).andExpect(status().isOk());
        }
        mvc.perform(get("/img/papers-v2/ape-logo.svg")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("image/svg+xml"));
        verifyNoCalculationReads();
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,STANDARD,false", "PRO,STANDARD,false", "STANDARD,AGENCY,false", "PRO,AGENCY,false",
            "STANDARD,STANDARD,true", "PRO,STANDARD,true", "STANDARD,AGENCY,true", "PRO,AGENCY,true"})
    void everyCombinationIsPublicWithSessionCsrf(String mode, String priceList, boolean authenticated) throws Exception {
        var csrf = csrfContext(authenticated ? login() : new MockHttpSession());
        var body = WITHOUT_FILM.replace("\"mode\":\"STANDARD\"", "\"mode\":\"" + mode + "\"")
                .replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"" + priceList + "\"");
        submit(body, csrf).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.production.price.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.production.price.details.paperRubles")
                        .value(priceList.equals("AGENCY") ? "18" : "20"));
        verify(service).calculate(any(), argThat(principal -> authenticated
                ? principal.map(Principal::getName).orElse("").equals("calculator-user") : principal.isEmpty()));
    }

    @Test
    void sessionTokenIsRequiredAndCannotBeReusedInAnotherOrReplacedSession() throws Exception {
        var old = csrfContext(login());
        var other = csrfContext(new MockHttpSession());
        csrfRefusal(postOrder(CARDS).session(old.session()));
        csrfRefusal(postOrder(CARDS).session(old.session()).header(old.header(), "invalid"));
        csrfRefusal(postOrder(CARDS).session(other.session()).header(old.header(), old.token()));
        csrfRefusal(postOrder(CARDS).session(other.session()).queryParam("_csrf", other.token()));
        old.session().invalidate();
        var replacement = new MockHttpSession();
        csrfRefusal(postOrder(CARDS).session(replacement).header(old.header(), old.token()));
        verifyNoCalculationReads();

        submit(CARDS, csrfContext(replacement)).andExpect(status().isOk());
        verify(service).calculate(any(), eq(Optional.empty()));
    }

    @ParameterizedTest
    @CsvSource({"GET,/api/calculator/v2/calculate", "HEAD,/api/calculator/v2/calculate",
            "POST,/calculator/v2", "POST,/api/calculator/v2/capabilities", "DELETE,/api/calculator/v2/paper-positions",
            "OPTIONS,/api/calculator/v2/calculate", "PUT,/api/calculator/v2/calculate",
            "POST,/api/calculator/v2/calculate/other", "GET,/api/calculator/v2/paper-positions/8",
            "GET,/api/calculator/unknown", "GET,/calculator/v2/other"})
    void unlistedMethodsAndNearbyPathsAreDenied(String method, String path) throws Exception {
        var csrf = csrfContext(login());
        mvc.perform(request(HttpMethod.valueOf(method), path).session(csrf.session()).header(csrf.header(), csrf.token()))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist(ERROR_HEADER));
        verifyNoCalculationReads();
    }

    @Test
    void anonymousUnsupportedApiMethodKeepsTheSiteAuthenticationEntryPoint() throws Exception {
        mvc.perform(get(CALCULATE)).andExpect(redirectedUrl("http://localhost/login"));
        mvc.perform(get("/api/calculator/v2/unknown")).andExpect(redirectedUrl("http://localhost/login"));
        verifyNoCalculationReads();
    }

    @Test
    void policySeesTheSameServerPrincipalAndRejectsDespiteImpersonationClaims() throws Exception {
        var csrf = csrfContext(login());
        doReturn(false).when(policy).permits(any(), eq(AGENCY_PRICE_LIST));
        mvc.perform(get(CAPS).session(csrf.session()).queryParam("role", "ADMIN").header("X-Role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceLists", not(hasItem("AGENCY"))));
        verify(policy).permits(argThat(CalculatorV2SecurityTest::isCalculatorUser), eq(AGENCY_PRICE_LIST));
        clearInvocations(technology, policy);

        var agency = WITHOUT_FILM.replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"AGENCY\"");
        mvc.perform(postOrder(agency).session(csrf.session()).header(csrf.header(), csrf.token())
                        .queryParam("principal", "admin").header("X-Role", "ADMIN"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(header().doesNotExist(ERROR_HEADER));
        verify(policy).permits(argThat(CalculatorV2SecurityTest::isCalculatorUser), eq(AGENCY_PRICE_LIST));
        verify(service).calculate(any(), argThat(CalculatorV2SecurityTest::isCalculatorUser));
        verifyNoInteractions(technology, transactions, papers);
    }

    @Test
    void accountConsistencyHeaderRemainsActiveWithoutGrantingIdentity() throws Exception {
        var anonymous = csrfContext(new MockHttpSession());
        mvc.perform(postOrder(CARDS).session(anonymous.session()).header(anonymous.header(), anonymous.token())
                        .header("X-APE-Expected-Account", "1")).andExpect(status().isUnauthorized());
        var authenticated = csrfContext(login());
        mvc.perform(postOrder(CARDS).session(authenticated.session()).header(authenticated.header(), authenticated.token())
                        .header("X-APE-Expected-Account", "2"))
                .andExpect(status().isForbidden()).andExpect(header().string(ERROR_HEADER, "account-changed"));
        verifyNoCalculationReads();
    }

    @Test
    void protectedJsonLimitsAndConflictingHeadersStillRejectBeforeService() throws Exception {
        var csrf = csrfContext(new MockHttpSession());
        submit(CARDS + "{}", csrf).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_JSON"));
        submit(addField(CARDS, "\"roles\":[\"ROLE_ADMIN\"]"), csrf)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        submit(CARDS + " ".repeat(16384), csrf).andExpect(status().isPayloadTooLarge());
        mvc.perform(postOrder(CARDS).session(csrf.session()).header(csrf.header(), csrf.token())
                        .header(HttpHeaders.CONTENT_LENGTH, "100").header(HttpHeaders.TRANSFER_ENCODING, "chunked"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(postOrder(CARDS).session(csrf.session()).header(csrf.header(), csrf.token())
                        .header(HttpHeaders.CONTENT_ENCODING, "gzip"))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoCalculationReads();
    }

    @Test
    void referenceFailuresAreIndependentAndInternalErrorsAreSanitized() throws Exception {
        when(papers.findCatalogRows()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
        mvc.perform(get(PAPER)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CONTEXT_UNAVAILABLE"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().string(not(containsString("PRIVATE_SQL"))));
        mvc.perform(get(CAPS)).andExpect(status().isOk());
        doReturn(List.of()).when(papers).findCatalogRows();
        when(technology.snapshot()).thenThrow(new DataAccessResourceFailureException("PRIVATE_SQL"));
        mvc.perform(get(CAPS)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CONTEXT_UNAVAILABLE"));
        mvc.perform(get(PAPER)).andExpect(status().isOk());
        doReturn(null).when(technology).snapshot();
        var csrf = csrfContext(new MockHttpSession());
        submit(CARDS, csrf).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CONTEXT_UNAVAILABLE"));
        doThrow(new IllegalStateException("PRIVATE_SQL")).when(service).calculate(any(), any());
        submit(CARDS, csrf).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("PRIVATE_SQL"))));
    }

    @ParameterizedTest
    @CsvSource({"4+0,102.0,120.0", "0+0,90.0,108.0"})
    void cardsKeepBothPriceBranchesAndActualMass(String chroma, String commercial, String production) throws Exception {
        var response = submit(CARDS.replace("4+0", chroma), csrfContext(new MockHttpSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.sheetMm.width").value("324"))
                .andExpect(jsonPath("$.order.sheetMm.height").value("487"))
                .andExpect(jsonPath("$.order.intervalMm").value("2.5"))
                .andExpect(jsonPath("$.commercial.layout.requiredSheets").value(2))
                .andExpect(jsonPath("$.production.layout.requiredSheets").value(3))
                .andExpect(jsonPath("$.commercial.lamination.rollWidthMm").value("330"))
                .andExpect(jsonPath("$.production.lamination.rollWidthMm").value("305"))
                .andExpect(jsonPath("$.commercial.price.details.totalRubles").value(commercial))
                .andExpect(jsonPath("$.production.price.details.totalRubles").value(production))
                .andExpect(jsonPath("$.diagnostics[*].code", hasItem("COMMERCIAL_ASSUMPTION")))
                .andExpect(jsonPath("$.mass.total.status").value("ESTIMATED")).andReturn();
        assertThat(new BigDecimal(body(response).at("/mass/total/grams").textValue())).isEqualByComparingTo("155.25");
        if (chroma.equals("0+0")) {
            assertThat(body(response).at("/production/price/details/printingRubles").textValue()).isEqualTo("0");
            verifyNoInteractions(printing);
        }
    }

    @Test
    void longSheetAndManualProSheetRemainDistinct() throws Exception {
        var csrf = csrfContext(new MockHttpSession());
        var longProduct = WITHOUT_FILM.replace("\"width\":\"50\",\"height\":\"90\"",
                "\"width\":\"200\",\"height\":\"500\"");
        submit(longProduct, csrf).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.sheetMm.height").value("650"))
                .andExpect(jsonPath("$.order.sheetSource").value("AUTOMATIC"))
                .andExpect(jsonPath("$.order.intervalMm").value("3"))
                .andExpect(jsonPath("$.production.price.details.longSheetMultiplier").value("1.5"));
        submit(addField(WITHOUT_FILM.replace("\"mode\":\"STANDARD\"", "\"mode\":\"PRO\""),
                        "\"sheetMm\":{\"width\":\"324\",\"height\":\"701\"}"), csrf)
                .andExpect(status().isOk()).andExpect(jsonPath("$.order.sheetMm.height").value("701"))
                .andExpect(jsonPath("$.order.sheetSource").value("MANUAL"))
                .andExpect(jsonPath("$.order.intervalSource").value("AUTOMATIC"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"sheetMm\":{\"width\":\"324\",\"height\":\"487\"}", "\"intervalMm\":\"2.5\""})
    void standardCannotOverrideEvenEqualValues(String field) throws Exception {
        submit(addField(CARDS, field), csrfContext(new MockHttpSession())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED")).andExpect(header().doesNotExist(ERROR_HEADER));
        verifyNoInteractions(technology, transactions, papers, printing, film, agencyFilm, finishing);
    }

    @Test
    void invalidCommandAndPartialPriceResultsKeepTheirSeparateStatuses() throws Exception {
        var csrf = csrfContext(new MockHttpSession());
        submit(CARDS.replace("\"quantity\":60", "\"quantity\":0"), csrf)
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_COMMAND"));
        when(printing.findAll()).thenReturn(List.of());
        submit(WITHOUT_FILM, csrf).andExpect(status().isOk())
                .andExpect(jsonPath("$.production.status").value("PLANNED"))
                .andExpect(jsonPath("$.production.price.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.production.price.diagnostics[*].code", hasItem("MISSING_RATE")))
                .andExpect(jsonPath("$.mass.paper.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.selection.selectedTotalRubles").doesNotExist());
        submit(WITHOUT_FILM.replace("paper_prices:8", "paper_prices:9"), csrf).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.diagnostics[*].code", hasItems("STALE_PAPER_SELECTION", "PAPER_PROFILE_UNAVAILABLE")))
                .andExpect(jsonPath("$.production").doesNotExist());
    }

    private MockHttpSession login() throws Exception {
        var account = TestAccounts.account(1, "calculator-user", "ROLE_USER");
        account.setPassword(passwords.encode("synthetic-login-password"));
        when(users.findByName(account.getName())).thenReturn(Optional.of(account));
        when(users.findById(1L)).thenReturn(Optional.of(account));

        var page = mvc.perform(get(CONTEXT)).andExpect(status().isOk()).andReturn();
        var token = (CsrfToken) page.getRequest().getAttribute("_csrf");
        var login = mvc.perform(post("/login").session((MockHttpSession) page.getRequest().getSession(false))
                        .param(token.getParameterName(), token.getToken())
                        .param("username", account.getName()).param("password", "synthetic-login-password"))
                .andExpect(redirectedUrl("/")).andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private SessionCsrf csrfContext(MockHttpSession session) throws Exception {
        var result = mvc.perform(get(CONTEXT).session(session)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn();
        var data = body(result);
        return new SessionCsrf((MockHttpSession) result.getRequest().getSession(false),
                data.get("csrfHeader").textValue(), data.get("csrfToken").textValue());
    }

    private ResultActions submit(String body, SessionCsrf csrf) throws Exception {
        return mvc.perform(postOrder(body).session(csrf.session()).header(csrf.header(), csrf.token()));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private void csrfRefusal(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isForbidden()).andExpect(header().string(ERROR_HEADER, "csrf"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    private void verifyNoCalculationReads() {
        verifyNoInteractions(service, technology, transactions, papers, printing, film, agencyFilm, finishing);
    }

    private static MockHttpServletRequestBuilder postOrder(String body) {
        return post(CALCULATE).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String addField(String json, String field) {
        return json.substring(0, json.lastIndexOf('}')) + "," + field + "}";
    }

    private static boolean isCalculatorUser(Optional<Principal> principal) {
        return principal.map(Principal::getName).filter("calculator-user"::equals).isPresent();
    }

    private record SessionCsrf(MockHttpSession session, String header, String token) {}
}
