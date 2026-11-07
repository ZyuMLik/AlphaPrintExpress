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
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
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

        // The printing section reads two entries by index.
        when(printingPrices.getAllPrice()).thenReturn(List.of(new PriceOfPrinting(), new PriceOfPrinting()));
        when(paperPrices.getAllPrice()).thenReturn(List.of());
        when(envelopePrices.getAllPrice()).thenReturn(List.of());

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
        assertThat(html).doesNotContain(value)
                .contains("<td>Ламинация " + escaped + "</td>",
                        "<td>Ламинация РА " + escaped + "</td>")
                .containsPattern("<td><b>32</b></td>\\s*<td>51</td>")
                .containsPattern("<td><b>75</b></td>\\s*<td>63</td>");
        assertThat(html).contains("<td class=\"text-start\"><b>Левая " + escaped + "</b>, <span>Тип A "
                        + escaped + "</span></td>",
                "<td class=\"text-start\"><b>Правая " + escaped + "</b>, <span>Тип B "
                        + escaped + "</span></td>")
                .contains("<td>12.5</td>", "<td>27.5</td>");
        mvc.perform(head("/prices")).andExpect(status().isOk());
    }

    private static PostPrintingProcessing processing(String name, String serviceType, double price) {
        var row = new PostPrintingProcessing();
        row.setName(name);
        row.setServiceType(serviceType);
        row.setPrice(price);
        return row;
    }
}
