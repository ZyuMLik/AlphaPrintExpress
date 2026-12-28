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
import java.util.List;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = PricesController.class, properties = {
        "spring.config.location=optional:classpath:/prices-rendering-test-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-prices-rendering-key"
})
@Import(SecurityConfig.class)
class PricesRenderingTest {
    private static final String ENVELOPE_HEADING = "<h2 id=\"prices-envelopes\">Конверты</h2>";
    private static final String ENVELOPE_NOTE = "Стоимость указана за конверт";
    private static final String ENVELOPE_ADD = "window.location.href = 'addPricesForEnvelopes'";
    private static final String ENVELOPE_EDIT = "action=\"pricesForEnvelopesEditing\"";

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository userRepository;
    @MockBean PricesService<PriceOfPrinting> printingPrices;
    @MockBean PricesService<PaperPrices> paperPrices;
    @MockBean PricesService<PricesForEnvelopes> envelopePrices;
    @MockBean PricesService<PriceOfLamination> laminationPrices;
    @MockBean PricesService<PriceOfLaminationAgency> agencyPrices;
    @MockBean PricesService<PostPrintingProcessing> processingPrices;

    @ParameterizedTest
    @ValueSource(strings = {"Резка & упаковка", "<img src=x onerror=alert(1)>", "<script>alert(1)</script>"})
    void publicPricesRenderNamesAndServiceTypesAsText(String value) throws Exception {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();

        var printing = new PriceOfPrinting();
        printing.setChroma("Пробная цветность");
        printing.setCirculationUpTo1(39);
        when(printingPrices.getAllPrice()).thenReturn(List.of(printing, new PriceOfPrinting()));

        var paper = new PaperPrices();
        paper.setName("Пробная дизайнерская бумага");
        paper.setDensity(300);
        paper.setFormat("SRA3");
        paper.setPrice(18);
        when(paperPrices.getAllPrice()).thenReturn(List.of(paper));

        var lamination = new PriceOfLamination();
        lamination.setName("Ламинация " + value);
        lamination.setMicrons(32);
        lamination.setCirculationUpTo1(51);
        when(laminationPrices.getAllPrice()).thenReturn(List.of(lamination));

        var agency = new PriceOfLaminationAgency();
        agency.setName("Ламинация РА " + value);
        agency.setMicrons(75);
        agency.setCirculationUpTo1(63);
        when(agencyPrices.getAllPrice()).thenReturn(List.of(agency));

        when(processingPrices.getAllPrice()).thenReturn(List.of(
                processing("Левая " + value, "Тип A " + value, 12.5),
                processing("Правая " + value, "Тип B " + value, 27.5)));

        String html = mvc.perform(get("/prices"))
                .andExpect(status().isOk())
                .andExpect(view().name("prices/prices"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String escaped = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        assertEnvelopesHidden(html);
        assertThat(html).doesNotContain(value)
                .containsPattern("<td>Пробная цветность</td>\\s*<td>39</td>")
                .containsPattern("<td>Пробная дизайнерская бумага</td>\\s*<td>300</td>"
                        + "\\s*<td>SRA3</td>\\s*<td>18</td>")
                .contains("<td>Ламинация " + escaped + "</td>",
                        "<td>Ламинация РА " + escaped + "</td>")
                .containsPattern("<td><b>32</b></td>\\s*<td>51</td>")
                .containsPattern("<td><b>75</b></td>\\s*<td data-agency-price=\"from1\">63</td>");
        assertThat(html).contains("<td class=\"text-start\"><b>Левая " + escaped + "</b>, <span>Тип A "
                        + escaped + "</span></td>",
                "<td class=\"text-start\"><b>Правая " + escaped + "</b>, <span>Тип B "
                        + escaped + "</span></td>")
                .contains("<td>12.5</td>", "<td>27.5</td>");
        mvc.perform(head("/prices")).andExpect(status().isOk());
        verifyNoInteractions(envelopePrices);
    }

    @Test
    @WithAccount(roles = "ADMIN")
    void envelopesAreHiddenByDefaultForAdmin() throws Exception {
        when(printingPrices.getAllPrice()).thenReturn(List.of(new PriceOfPrinting(), new PriceOfPrinting()));

        String html = mvc.perform(get("/prices"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertEnvelopesHidden(html);
        verifyNoInteractions(envelopePrices);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GUEST", "USER", "ADMIN"})
    void rendersTheSharedShellAndRoleAppropriateActions(String role) throws Exception {
        when(printingPrices.getAllPrice()).thenReturn(List.of(new PriceOfPrinting(), new PriceOfPrinting()));

        var film = new PriceOfLaminationAgency();
        film.setId(11);
        film.setName("Агентская плёнка");
        film.setMicrons(32);
        when(agencyPrices.getAllPrice()).thenReturn(List.of(film));

        var request = get("/prices");
        if (!role.equals("GUEST")) {
            request.with(TestAccounts.login(userRepository, role));
        }
        String html = mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html.contains("<body class=\"prices-page\" data-theme=\"base\">")).isTrue();
        assertThat(html.contains("<header class=\"pv2-nav\">")).isTrue();
        assertThat(html.contains("href=\"/prices\" aria-current=\"page\"")).isTrue();
        assertThat(html.contains("src=\"/img/papers-v2/ape-logo.svg\"")).isTrue();
        assertThat(List.of("/papers", "/calculator/v2").stream()
                .allMatch(link -> html.contains("href=\"" + link + "\""))).isTrue();
        assertThat(html).doesNotContain("href=\"/aboutCompany\"");
        assertThat(List.of("/css/papers-v2.css", "/css/seasonal-winter.css", "/css/prices.css",
                        "/js/papers-v2/navigation.js", "/js/papers-v2/seasonal-winter.js", "/js/prices.js", "/js/prices-scroll.js").stream()
                .allMatch(html::contains)).isTrue();
        assertThat(List.of("logoAPEprices.png", "sticky-top", "/js/blocks.js", "/js/papers-v2/ui.js",
                "/js/calculator/v2/setup.mjs", "id=\"stockScroll\"").stream().noneMatch(html::contains)).isTrue();
        assertThat(Pattern.compile("<section class=\"prices-card(?: [^\"]+)?\"").matcher(html).results().count())
                .isEqualTo(5);
        assertThat(Pattern.compile("<th scope=\"col\"").matcher(html).find()).isTrue();
        assertThat(html.contains("href=\"/login\"")).isEqualTo(role.equals("GUEST"));
        assertThat(html.contains("action=\"/logout\"")).isNotEqualTo(role.equals("GUEST"));
        assertThat(html.contains("window.location.href = 'addPaperPrices'")).isEqualTo(role.equals("ADMIN"));
        assertThat(html.contains("value=\"0\" class=\"prices-action\"")).isEqualTo(role.equals("ADMIN"));
        boolean admin = role.equals("ADMIN");
        assertThat(html.contains("data-agency-api=\"/api/prices/lamination/agency\" data-actor=\"1\"")).isEqualTo(admin);
        assertThat(html.contains("data-agency-edit=\"11\"")).isEqualTo(admin);
        assertThat(html.contains("src=\"/js/prices-agency-editor.mjs\"")).isEqualTo(admin);
        String agencyHeader = html.substring(html.indexOf("table-header-laminations-agency"),
                html.indexOf("</tr>", html.indexOf("table-header-laminations-agency")));
        assertThat(Pattern.compile("<th ").matcher(agencyHeader).results().count()).isEqualTo(admin ? 10 : 9);
    }

    private static void assertEnvelopesHidden(String html) {
        assertThat(html.contains(ENVELOPE_HEADING)).as("Envelope heading is absent").isFalse();
        assertThat(html.contains(ENVELOPE_NOTE)).as("Envelope pricing note is absent").isFalse();
        assertThat(html.contains(ENVELOPE_ADD)).as("Envelope add button is absent").isFalse();
        assertThat(html.contains(ENVELOPE_EDIT)).as("Envelope edit form is absent").isFalse();
    }

    @Nested
    @TestPropertySource(properties = "ape.prices.envelopes.enabled=true")
    class EnvelopesEnabled {
        @Autowired MockMvc enabledMvc;
        @Autowired UserRepository enabledUserRepository;
        @Autowired PricesService<PriceOfPrinting> enabledPrintingPrices;
        @Autowired PricesService<PricesForEnvelopes> enabledEnvelopePrices;

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void rendersEnvelopePricesWithActionsReservedForAdmin(boolean admin) throws Exception {
            when(enabledPrintingPrices.getAllPrice())
                    .thenReturn(List.of(new PriceOfPrinting(), new PriceOfPrinting()));
            var envelope = new PricesForEnvelopes();
            envelope.setId(42);
            envelope.setName("Пробный конверт");
            envelope.setDensity(80);
            envelope.setFormat("C5");
            envelope.setPrice(25);
            when(enabledEnvelopePrices.getAllPrice()).thenReturn(List.of(envelope));

            var request = get("/prices");
            if (admin) {
                request.with(TestAccounts.login(enabledUserRepository, "ADMIN"));
            }
            String html = enabledMvc.perform(request)
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

            assertThat(html.contains(ENVELOPE_HEADING)).as("Envelope heading is present").isTrue();
            assertThat(html.contains(ENVELOPE_NOTE)).as("Envelope pricing note is present").isTrue();
            assertThat(Pattern.compile("<td>Пробный конверт</td>\\s*<td>80</td>"
                    + "\\s*<td>C5</td>\\s*<td>25</td>").matcher(html).find())
                    .as("Envelope row contains its name, density, format and price").isTrue();
            assertThat(html.contains(ENVELOPE_ADD)).as("Envelope add button visibility").isEqualTo(admin);
            assertThat(html.contains(ENVELOPE_EDIT)).as("Envelope edit form visibility").isEqualTo(admin);
            verify(enabledEnvelopePrices).getAllPrice();
        }
    }

    private static PostPrintingProcessing processing(String name, String serviceType, double price) {
        var row = new PostPrintingProcessing();
        row.setName(name);
        row.setServiceType(serviceType);
        row.setPrice(price);
        return row;
    }
}
