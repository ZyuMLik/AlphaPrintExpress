package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.PricesController;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.model.PricesForEnvelopes;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = PricesController.class, properties = {
        "spring.config.location=optional:classpath:/price-editing-test-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-price-editing-key"
})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@WithAccount(roles = "ADMIN")
class PriceEditingRenderingTest {
    private static final String PAYLOAD = "\" autofocus onfocus=\"alert(1)\"><script>alert(2)</script>"
            + "<img src=x onerror=alert(3)> & товар";
    private static final String ESCAPED = "&quot; autofocus onfocus=&quot;alert(1)&quot;&gt;"
            + "&lt;script&gt;alert(2)&lt;/script&gt;&lt;img src=x onerror=alert(3)&gt; &amp; товар";

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository userRepository;
    @MockBean PricesService<PriceOfPrinting> printingPrices;
    @MockBean PricesService<PaperPrices> paperPrices;
    @MockBean PricesService<PricesForEnvelopes> envelopePrices;
    @MockBean PricesService<PriceOfLamination> laminationPrices;
    @MockBean PricesService<PriceOfLaminationAgency> agencyPrices;
    @MockBean PricesService<PostPrintingProcessing> processingPrices;

    @BeforeEach
    void verifyDatabaseIsolation() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    void existingRecordIsRenderedAsText(Form form) throws Exception {
        stubExistingRecords();
        String html = mvc.perform(get("/" + form.edit()).param("priceID", "42"))
                .andExpect(status().isOk()).andExpect(view().name("prices/" + form.template()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertSafeForm(html, form, form.title("Изменение цены на "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/addPricesForEnvelopes", "/pricesForEnvelopesEditing"})
    void directEnvelopeFormRequiresAdminWhileSectionIsHidden(String path) throws Exception {
        mvc.perform(get(path).param("priceID", "42").with(anonymous())).andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost/login"));
        mvc.perform(get(path).param("priceID", "42").with(TestAccounts.login(userRepository, "USER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(envelopePrices);

        stubExistingRecords();
        mvc.perform(get(path).param("priceID", "42").with(TestAccounts.login(userRepository, "ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("prices/prices-for-envelopes-editing"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    void rejectedSubmissionKeepsInputAndHeadingAsText(Form form) throws Exception {
        String html = mvc.perform(post("/" + form.save()).with(csrf()).param("id", "42")
                        .param(form.textField(), PAYLOAD).param(form.invalidField(), form.invalidValue()))
                .andExpect(status().isOk()).andExpect(view().name("prices/" + form.template()))
                .andExpect(model().attributeHasFieldErrors(form.modelName(), form.invalidField()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertSafeForm(html, form, form.title("Ошибка сохранения "));
        assertThat(html.contains(form.validationMessage())).as("Validation message is visible").isTrue();
        verifyNoInteractions(printingPrices, paperPrices, envelopePrices, laminationPrices, processingPrices);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    void validPriceSaveRequiresAdminAndCsrf(Form form) throws Exception {
        mvc.perform(validSubmission(form)).andExpect(status().isForbidden());
        mvc.perform(validSubmission(form).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(validSubmission(form).with(TestAccounts.login(userRepository, "USER")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(printingPrices, paperPrices, envelopePrices, laminationPrices, processingPrices);

        mvc.perform(validSubmission(form).with(TestAccounts.login(userRepository, "ADMIN")).with(csrf()))
                .andExpect(status().isFound()).andExpect(redirectedUrl("prices"));
        PricesService<?> service = switch (form.save()) {
            case "paperPricesEditingSave" -> paperPrices;
            case "pricesForEnvelopesSave" -> envelopePrices;
            case "priceOfLaminationSave" -> laminationPrices;
            case "postPrintingProcessingPricesEditingSave" -> processingPrices;
            case "priceOfPrintingEditingSave" -> printingPrices;
            default -> throw new IllegalArgumentException(form.save());
        };
        verify(service).savePrice(org.mockito.ArgumentMatchers.any());
    }

    private static MockHttpServletRequestBuilder validSubmission(Form form) {
        var request = post("/" + form.save()).param("id", "42").param(form.textField(), "Sample");
        return switch (form.save()) {
            case "paperPricesEditingSave" -> request.param("density", "300").param("format", "SRA3")
                    .param("price", "10").param("priceAgency", "12");
            case "pricesForEnvelopesSave" -> request.param("density", "80").param("format", "C5")
                    .param("price", "10");
            case "postPrintingProcessingPricesEditingSave" -> request.param("serviceType", "per sheet")
                    .param("price", "10");
            case "priceOfLaminationSave" -> circulationPrices(request.param("microns", "32"),
                    1, 10, 25, 50, 100, 250, 500);
            case "priceOfPrintingEditingSave" -> circulationPrices(request, 1, 5, 10, 20, 30, 50,
                    100, 200, 300, 500, 1000);
            default -> throw new IllegalArgumentException(form.save());
        };
    }

    private static MockHttpServletRequestBuilder circulationPrices(MockHttpServletRequestBuilder request, int... limits) {
        for (int limit : limits) {
            request.param("circulationUpTo" + limit, "10");
        }
        return request;
    }

    private static void assertSafeForm(String html, Form form, String title) {
        // Do not include the rendered page (and its CSRF token) in assertion output.
        assertThat(html.contains("<h2>" + title + ESCAPED + "</h2>"))
                .as("Heading renders the payload as text").isTrue();
        assertThat(html.contains("name=\"" + form.textField() + "\" value=\"" + ESCAPED + "\""))
                .as("Input keeps the escaped value in its attribute").isTrue();
        assertThat(Stream.of("action=\"" + form.save() + "\"", "method=\"post\"",
                        "name=\"id\" value=\"42\"", "name=\"_csrf\"").allMatch(html::contains))
                .as("Form action, method, record ID and CSRF field are intact").isTrue();
        assertThat(Stream.of("<script>alert(2)</script>", "<img src=x onerror=alert(3)>",
                        "\" autofocus onfocus=\"alert(1)\"").noneMatch(html::contains))
                .as("No injected tags or event-handler attribute").isTrue();
    }

    private void stubExistingRecords() {
        var paper = new PaperPrices();
        paper.setId(42);
        paper.setName(PAYLOAD);
        when(paperPrices.getPrice(42)).thenReturn(paper);
        var envelope = new PricesForEnvelopes();
        envelope.setId(42);
        envelope.setName(PAYLOAD);
        when(envelopePrices.getPrice(42)).thenReturn(envelope);
        var lamination = new PriceOfLamination();
        lamination.setId(42);
        lamination.setName(PAYLOAD);
        when(laminationPrices.getPrice(42)).thenReturn(lamination);
        var processing = new PostPrintingProcessing();
        processing.setId(42);
        processing.setName(PAYLOAD);
        when(processingPrices.getPrice(42)).thenReturn(processing);
        var printing = new PriceOfPrinting();
        printing.setId(42);
        printing.setChroma(PAYLOAD);
        when(printingPrices.getPrice(42)).thenReturn(printing);
    }

    static Stream<Form> forms() {
        return Stream.of(
                new Form("paperPricesEditing", "paperPricesEditingSave", "paper-prices-editing",
                        "paperPrices", "name", "density", "0", "Укажите плотность бумаги!"),
                new Form("pricesForEnvelopesEditing", "pricesForEnvelopesSave", "prices-for-envelopes-editing",
                        "pricesForEnvelopes", "name", "density", "0", "Укажите плотность конверта!"),
                new Form("priceOfLaminationEditing", "priceOfLaminationSave", "price-of-lamination-editing",
                        "priceOfLamination", "name", "microns", "0", "Не может быть меньше микрона!"),
                new Form("postPrintingProcessingPricesEditing", "postPrintingProcessingPricesEditingSave",
                        "post-printing-processing-prices-editing", "postPrintingProcessingPrices",
                        "name", "serviceType", "", "Это обязательное поле!"),
                new Form("priceOfPrintingEditing", "priceOfPrintingEditingSave", "price-of-printing-editing",
                        "priceOfPrinting", "chroma", "circulationUpTo1", "0", "Не может быть бесплатным!"));
    }

    record Form(String edit, String save, String template, String modelName, String textField,
                String invalidField, String invalidValue, String validationMessage) {
        String title(String nameTitle) {
            return textField.equals("chroma") ? "Изменение цен " : nameTitle;
        }

        @Override public String toString() {
            return template;
        }
    }
}
