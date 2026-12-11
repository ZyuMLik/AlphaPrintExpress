package com.zyumlik.springboot.alphaprintexpress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.CalculatorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.CalculatorRestController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.SessionContextController;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PlotterCirclesService;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = {CalculatorController.class, CalculatorRestController.class, SessionContextController.class}, properties = {
        "spring.config.location=optional:classpath:/calculator-rendering-test-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-calculator-rendering-key"
})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class CalculatorPricesRenderingTest {
    private static final String PAPER = "Бумага <img src=x onerror=alert(1)>";
    private static final String LAMINATION = "Плёнка <svg onload=alert(2)>";
    private static final String CHROMA = "4+0 <script>alert(3)</script>";

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @Autowired ObjectMapper json;
    @MockBean UserRepository userRepository;
    @MockBean PlotterCirclesService plotterCirclesService;
    @MockBean PricesService<PriceOfPrinting> printingPrices;
    @MockBean PricesService<PaperPrices> paperPrices;
    @MockBean PricesService<PriceOfLamination> laminationPrices;
    @MockBean PricesService<PriceOfLaminationAgency> agencyPrices;
    @MockBean PricesService<PostPrintingProcessing> processingPrices;

    @BeforeEach
    void pricesFromIsolatedFixtures() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
        var paper = new PaperPrices();
        paper.setName(PAPER);
        paper.setDensity(300);
        paper.setPrice(10);
        when(paperPrices.getAllPrice()).thenReturn(List.of(paper));
        var lamination = new PriceOfLamination();
        lamination.setName(LAMINATION);
        lamination.setMicrons(32);
        lamination.setCirculationUpTo1(5);
        when(laminationPrices.getAllPrice()).thenReturn(List.of(lamination));
        when(printingPrices.getAllPrice()).thenReturn(List.of(new PriceOfPrinting(), new PriceOfPrinting()));
        when(processingPrices.getAllPrice()).thenReturn(
                List.of("Резка", "Биговка", "Переплет скобой", "Фальцовка", "Перфорация", "Сверление").stream()
                        .map(name -> {
                            var row = new PostPrintingProcessing();
                            row.setName(name);
                            row.setPrice(1);
                            return row;
                        }).toList());
        when(plotterCirclesService.getAllPlotterCircles()).thenReturn(List.of());
    }

    @Test
    void publicFormEscapesCatalogOptionsAndResultWithSessionCsrf() throws Exception {
        MvcResult page = openCalculator();
        assertThat(html(page)).contains("value=\"" + escaped(PAPER) + "\"")
                .doesNotContain("<img src=x onerror=alert(1)>");
        CsrfToken token = csrfToken(page);
        MockHttpSession session = session(page);
        mvc.perform(form().session(session)).andExpect(status().isForbidden());
        mvc.perform(form().session(session).param(token.getParameterName(), "invalid"))
                .andExpect(status().isForbidden());

        MvcResult result = mvc.perform(form().session(session).param(token.getParameterName(), token.getToken()))
                .andExpect(status().isOk())
                .andExpect(view().name("calculator/calculator-prices"))
                .andReturn();
        assertThat(html(result))
                .contains("Стоимость тиража - 30,00 руб", "Листов на тираж потребуется - 2 л",
                        "<b>210х297 мм, " + escaped(CHROMA) + ", " + escaped(PAPER) + " 300 г,</b>",
                        "<b>ламинация " + escaped(LAMINATION.toLowerCase(java.util.Locale.ROOT)) + " 32 мкн,</b>")
                .doesNotContain("<img src=x onerror=alert(1)>", "<svg onload=alert(2)>", "<script>alert(3)</script>");
    }

    @Test
    void publicJsonCalculationRequiresCsrfHeaderFromTheSameSession() throws Exception {
        MvcResult page = openCalculator();
        CsrfToken token = csrfToken(page);
        MockHttpSession session = session(page);
        // Check the value consumed by the browser without including tokens in assertion output.
        assertThat(html(page).contains("name=\"_csrf\" content=\"" + token.getToken() + "\"")).isTrue();
        assertThat(html(page)).contains("name=\"_csrf_header\" content=\"" + token.getHeaderName() + "\"");

        mvc.perform(api().session(session)).andExpect(status().isForbidden());
        mvc.perform(api().session(session).header(token.getHeaderName(), "invalid"))
                .andExpect(status().isForbidden());
        mvc.perform(api().session(session(openCalculator())).header(token.getHeaderName(), token.getToken()))
                .andExpect(status().isForbidden());
        mvc.perform(api().session(session).header(token.getHeaderName(), token.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value("30,00"))
                .andExpect(jsonPath("$.quantityOfSheets").value("2"))
                .andExpect(jsonPath("$.cuttingResult").value("2"));
    }

    @Test
    void expiredSessionRejectsStaleCsrfForCalculatorRequests() throws Exception {
        MvcResult page = openCalculator();
        MockHttpSession expired = session(page);
        CsrfToken token = csrfToken(page);
        expired.invalidate();

        mvc.perform(api().session(expired).header(token.getHeaderName(), token.getToken()))
                .andExpect(status().isForbidden());
        mvc.perform(form().session(expired).header(token.getHeaderName(), token.getToken()))
                .andExpect(status().isForbidden());

        var fresh = mvc.perform(get(SessionContextController.PATH)).andExpect(status().isOk()).andReturn();
        var csrf = json.readTree(fresh.getResponse().getContentAsString());
        mvc.perform(api().session(session(fresh))
                        .header(csrf.get("csrfHeader").asText(), csrf.get("csrfToken").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.price").value("30,00"));
    }

    @Test
    void allPublicCalculatorPagesSupportGetAndHead() throws Exception {
        var cuttingResult = get("/calculatorCuttingResult")
                .param("widthProduct", "55").param("heightProduct", "85")
                .param("widthPaper", "324").param("heightPaper", "487")
                .param("cutMarksDistance", "3").param("quantityOfProduct", "1");
        mvc.perform(get("/calculatorCutting")).andExpect(status().isOk());
        mvc.perform(head("/calculatorCutting")).andExpect(status().isOk());
        mvc.perform(cuttingResult).andExpect(status().isOk());
        mvc.perform(head("/calculatorCuttingResult").param("widthProduct", "55")
                        .param("heightProduct", "85").param("widthPaper", "324")
                        .param("heightPaper", "487").param("cutMarksDistance", "3")
                        .param("quantityOfProduct", "1"))
                .andExpect(status().isOk());
        for (String path : List.of("/calculatorPrices", "/calculatorPricesResult",
                "/calculatorPricesBrochures", "/calculatorPricesResultBrochures", "/plotterCircles")) {
            mvc.perform(get(path)).andExpect(status().isOk());
            mvc.perform(head(path)).andExpect(status().isOk());
        }
    }

    @Test
    void publicPlotterRestReadAndWriteKeepMethodAndCsrfBoundaries() throws Exception {
        mvc.perform(get("/api/plotterCircles")).andExpect(status().isOk());
        mvc.perform(head("/api/plotterCircles")).andExpect(status().isOk());
        mvc.perform(get("/api/plotterCircles/1")).andExpect(status().isOk());
        mvc.perform(head("/api/plotterCircles/1")).andExpect(status().isOk());
        mvc.perform(post("/api/plotterCirclesDiameter").contentType(MediaType.APPLICATION_JSON).content("1"))
                .andExpect(status().isForbidden());
        MvcResult page = openCalculator();
        CsrfToken token = csrfToken(page);
        mvc.perform(post("/api/plotterCirclesDiameter").session(session(page))
                        .header(token.getHeaderName(), token.getToken())
                        .contentType(MediaType.APPLICATION_JSON).content("1"))
                .andExpect(status().isOk());
    }

    @Test
    void brochurePostRequiresCsrfAndAcceptsValidForm() throws Exception {
        MvcResult page = mvc.perform(get("/calculatorPricesBrochures"))
                .andExpect(status().isOk()).andReturn();
        MockHttpSession session = session(page);
        CsrfToken token = csrfToken(page);
        mvc.perform(brochureForm().session(session)).andExpect(status().isForbidden());
        mvc.perform(brochureForm().session(session).param(token.getParameterName(), "invalid"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(printingPrices, processingPrices);
        mvc.perform(brochureForm().session(session).param(token.getParameterName(), token.getToken()))
                .andExpect(status().isOk()).andExpect(view().name("calculator/calculator-prices-brochures"));
        verify(printingPrices).getAllPrice();
        verify(processingPrices).getAllPrice();
    }

    @Test
    void plotterPutRequiresAdminAndCsrfAndCallsService() throws Exception {
        mvc.perform(put("/api/plotterCircles").with(authenticated("ROLE_USER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"diameter\":100}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/plotterCircles").with(authenticated("ROLE_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"diameter\":100}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/plotterCircles").with(authenticated("ROLE_ADMIN")).with(csrf().useInvalidToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"diameter\":100}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(plotterCirclesService);
        mvc.perform(put("/api/plotterCircles").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"diameter\":100}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.diameter").value(100));
        verify(plotterCirclesService).savePlotterCircles(
                org.mockito.ArgumentMatchers.argThat(plotter -> plotter.getDiameter() == 100));
    }

    private MvcResult openCalculator() throws Exception {
        var page = mvc.perform(get("/calculatorPrices"))
                .andExpect(status().isOk()).andExpect(view().name("calculator/calculator-prices"))
                .andReturn();
        assertThat(page.getResponse().getContentAsString())
                .containsSubsequence("href=\"/calculator/v2\"", "href=\"/calculatorPrices\"")
                .containsPattern("<a(?=[^>]*href=\"/calculatorPrices\")(?=[^>]*aria-current=\"page\")[^>]*>");
        return page;
    }

    private static MockHttpServletRequestBuilder form() {
        return post("/calculatorPricesResult")
                .param("priceType", "general").param("widthProduct", "210").param("heightProduct", "297")
                .param("widthPaper", "324").param("heightPaper", "487").param("cutMarksDistance", "3")
                .param("quantityOfProduct", "4").param("chroma", CHROMA)
                .param("namePaper", PAPER).param("density", "300").param("nameLamination", LAMINATION)
                .param("microns", "32").param("postPrintingProcessing", "endList");
    }

    private static MockHttpServletRequestBuilder brochureForm() {
        return post("/calculatorPricesResultBrochures")
                .param("priceType", "general").param("widthProduct", "210")
                .param("heightProduct", "297").param("quantityOfProduct", "2")
                .param("methodOfAssembly", "Переплет скобой").param("sideOfAssembly", "longSide")
                .param("chromaCover", "4+0").param("namePaperCover", PAPER).param("densityCover", "300")
                .param("widthPaperCover", "324").param("heightPaperCover", "487")
                .param("nameLaminationCover", "Без ламинации").param("micronsCover", "32")
                .param("chromaBlock", "4+4").param("quantityPagesOfBlock", "4")
                .param("namePaperBlock", PAPER).param("densityBlock", "300")
                .param("widthPaperBlock", "324").param("heightPaperBlock", "487")
                .param("nameLaminationBlock", "Без ламинации").param("micronsBlock", "32")
                .param("postPrintingProcessing", "endList");
    }

    private MockHttpServletRequestBuilder api() throws Exception {
        var calculator = new Calculator();
        calculator.setPriceType("general");
        calculator.setWidthProduct(210);
        calculator.setHeightProduct(297);
        calculator.setWidthPaper(324);
        calculator.setHeightPaper(487);
        calculator.setCutMarksDistance(3);
        calculator.setQuantityOfProduct(4);
        calculator.setChroma(CHROMA);
        calculator.setNamePaper(PAPER);
        calculator.setDensity(300);
        calculator.setNameLamination(LAMINATION);
        calculator.setMicrons(32);
        calculator.setPostPrintingProcessing(List.of());
        return post("/api/calculatorPricesResult").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(calculator));
    }

    private RequestPostProcessor authenticated(String role) {
        MyUser account = TestAccounts.account(1, "calculator-actor", role);
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(account));
        return user(new MyUserDetails(account));
    }

    private static CsrfToken csrfToken(MvcResult result) {
        return (CsrfToken) result.getRequest().getAttribute(CsrfToken.class.getName());
    }

    private static MockHttpSession session(MvcResult result) {
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static String html(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String escaped(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
