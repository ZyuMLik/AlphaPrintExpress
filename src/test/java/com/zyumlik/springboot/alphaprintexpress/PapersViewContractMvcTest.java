package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = PaperController.class, properties = {
        "spring.config.location=optional:classpath:/papers-view-contract-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-papers-view-contract-key"
})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PapersViewContractMvcTest {
    private static final Pattern PAPER_ROW = Pattern.compile(
            "<tr\\b[^>]*\\sid=\"(\\d+)\"[^>]*>(.*?)</tr>", Pattern.DOTALL);
    private static final Pattern TABLE_CELL = Pattern.compile("<td\\b([^>]*)>(.*?)</td>", Pattern.DOTALL);

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository userRepository;
    @MockBean PaperService paperService;
    @MockBean OfficeService officeService;
    @MockBean PaperWriteService paperWriteService;

    @BeforeEach
    void setUpIsolatedInventory() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();

        Paper linen = paper(11, "B2", "Вельвет-лён", 240, -1, 1);
        Paper plastic = paper(12, "D4", "Матовый ПЛАСТИК", 150, 0, 4);
        Paper cardboard = paper(21, "A1", "Картон белый", 350, 19, 2);
        Paper texturedPaper = paper(22, "C3", "Бумага лен", 200, 20, 3);
        when(officeService.getOffice(1)).thenReturn(office(1, "Крылова", linen, plastic));
        when(officeService.getOffice(2)).thenReturn(office(2, "Маркса", cardboard, texturedPaper));
        when(paperService.getAllPapers()).thenReturn(List.of(cardboard, linen, plastic, texturedPaper));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/papers"})
    void publicCatalogueRendersBothOfficesByMostRecentChange(String path) throws Exception {
        assertThat(renderedIds(render(get(path), "papers/papers"))).containsExactly(12, 22, 21, 11);
        verifyNoInteractions(officeService);
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource({
            "/papersKrilova, 1, papers/papers-krilova, 12, 11",
            "/papersMarksa, 2, papers/papers-marksa, 22, 21"
    })
    void publicOfficeCatalogueRendersOnlyItsOwnPapers(String path, int officeId, String viewName,
                                                      int newer, int older) throws Exception {
        assertThat(renderedIds(render(get(path), viewName))).containsExactly(newer, older);
        verify(officeService).getOffice(officeId);
        verifyNoInteractions(paperService);
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    @Test
    void searchIsPublicForGetAndHead() throws Exception {
        assertThat(renderedIds(render(search("Картон", 1), "papers/papers"))).containsExactly(21);
        mvc.perform(head("/searchPapers").param("name", "Картон").param("sort", "1"))
                .andExpect(status().isOk());
    }

    @Test
    void legacyViewKeepsReadingAndJournalWhilePausedWithoutAdvertisingWrites() throws Exception {
        for (String path : List.of("/papers", "/papersKrilova", "/papersMarksa")) {
            String admin = mvc.perform(get(path).with(TestAccounts.login(userRepository, "ADMIN")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(admin).contains("Изменения бумаги временно приостановлены.", "История изменений в бумаге")
                    .doesNotContain("papersEditing.js", "modal-window", "addNewPaper");
            String superAdmin = mvc.perform(get(path).with(TestAccounts.login(userRepository, "SUPER_ADMIN")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(superAdmin).contains("Изменения бумаги временно приостановлены.")
                    .doesNotContain(">Удалить</button>");
        }
    }

    @ParameterizedTest
    @CsvSource({"11, --, false", "12, 0, true", "21, 19, true", "22, 20, false"})
    void rendersStockBoundaries(int paperId, String displayedStock, boolean lowStock) throws Exception {
        MatchResult stockCell = cellsOf(render(get("/papers"), "papers/papers"), paperId).get(4);
        assertThat(stockCell.group(2).strip()).isEqualTo(displayedStock);
        assertThat(stockCell.group(1).contains("text-bg-info")).isEqualTo(lowStock);
    }

    @ParameterizedTest
    @CsvSource({"11, 240 г/м2", "12, 150 мкн"})
    void rendersDensityInTheExistingUnits(int paperId, String displayedDensity) throws Exception {
        MatchResult densityCell = cellsOf(render(get("/papers"), "papers/papers"), paperId).get(2);
        assertThat(densityCell.group(2).strip()).isEqualTo(displayedDensity);
    }

    @ParameterizedTest
    @MethodSource("searchCases")
    void searchesByNameUsingExistingNormalization(String query, List<Integer> expectedIds) throws Exception {
        assertThat(renderedIds(render(search(query, 1), "papers/papers")))
                .containsExactlyElementsOf(expectedIds);
    }

    static Stream<Arguments> searchCases() {
        return Stream.of(
                Arguments.of("  БЕЛЫЙ картон  ", List.of(21)),
                Arguments.of("ЛЕН", List.of(22, 11)),
                Arguments.of("ЛЁН", List.of(22, 11)),
                Arguments.of("лен-ВЕЛЬВЕТ", List.of(11)),
                Arguments.of("белый-лён", List.of())
        );
    }

    @ParameterizedTest(name = "sort={0} ({1})")
    @CsvSource({
            "0, change date descending, 12, 22, 21, 11",
            "1, name ascending, 22, 11, 21, 12",
            "2, cell ascending, 21, 11, 22, 12",
            "3, stock ascending, 11, 12, 21, 22",
            "4, density ascending, 12, 22, 11, 21"
    })
    void searchUsesTheRequestedSortOrder(int sort, String criterion,
                                         int first, int second, int third, int fourth) throws Exception {
        assertThat(renderedIds(render(search("", sort), "papers/papers")))
                .as(criterion)
                .containsExactly(first, second, third, fourth);
    }

    @ParameterizedTest
    @CsvSource({
            "/, papers/papers",
            "/papers, papers/papers",
            "/papersKrilova, papers/papers-krilova",
            "/papersMarksa, papers/papers-marksa"
    })
    void emptyInventoryRendersTableWithoutPaperRows(String path, String viewName) throws Exception {
        when(paperService.getAllPapers()).thenReturn(List.of());
        when(officeService.getOffice(1)).thenReturn(office(1, "Крылова"));
        when(officeService.getOffice(2)).thenReturn(office(2, "Маркса"));

        String html = mvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(view().name(viewName))
                .andExpect(model().attribute("allPapers", List.of()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains(">Наименование</th>", ">Остаток</th>");
        assertThat(renderedIds(html)).isEmpty();
    }

    private String render(MockHttpServletRequestBuilder request, String viewName) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name(viewName))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static MockHttpServletRequestBuilder search(String name, int sort) {
        return get("/searchPapers").param("name", name).param("sort", Integer.toString(sort));
    }

    private static List<Integer> renderedIds(String html) {
        return PAPER_ROW.matcher(html).results().map(row -> Integer.parseInt(row.group(1))).toList();
    }

    private static List<MatchResult> cellsOf(String html, int paperId) {
        String row = PAPER_ROW.matcher(html).results()
                .filter(result -> result.group(1).equals(Integer.toString(paperId)))
                .map(result -> result.group(2))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No rendered row for paper " + paperId));
        return TABLE_CELL.matcher(row).results().toList();
    }

    private static Paper paper(int id, String cell, String name, int density, int sheets, int changeOrder) {
        var paper = new Paper();
        paper.setId(id);
        paper.setCell(cell);
        paper.setName(name);
        paper.setDensity(density);
        paper.setSheets(sheets);
        paper.setWidth(324);
        paper.setHeight(487);
        paper.setDateOfChanges(new Date(changeOrder * 1000L));
        return paper;
    }

    private static Office office(int id, String name, Paper... papers) {
        var office = new Office();
        office.setId(id);
        office.setOffice(name);
        office.setPaperList(List.of(papers));
        for (Paper paper : papers) {
            paper.setOfficePaper(office);
        }
        return office;
    }
}
