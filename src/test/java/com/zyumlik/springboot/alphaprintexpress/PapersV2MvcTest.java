package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.PaperWritePolicy;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = PaperController.class, properties = {
        "spring.config.location=optional:classpath:/isolated-tests/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-papers-v2-mvc-key", "ape.papers.view-mode=v2",
        "ape.papers.write-mode=protected", "ape.papers.protected-editor.enabled=true",
        "ape.papers.protected-editor.legacy-writers-drained=true"
})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PapersV2MvcTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository users;
    @MockBean PaperService papers;
    @MockBean OfficeService offices;
    @MockBean PaperWriteService writes;

    private final Office krilova = office(1, "Крылова");
    private final Office marksa = office(2, "Маркса");
    private final Paper literal = paper(1, "Мёл 300 <пробник>", "А-1", 100, krilova);
    private final Paper density = paper(2, "Мелованная", "Б-1", 300, marksa);
    private final Paper other = paper(3, "Мелованная <лист>", "Б-2", 300, marksa);

    @BeforeEach
    void inventory() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
        assertThat(context.getBeanNamesForType(PapersV2LabController.class)).isEmpty();
        krilova.setPaperList(List.of(literal));
        marksa.setPaperList(List.of(density, other));
        when(offices.getOffice(1)).thenReturn(krilova);
        when(offices.getOffice(2)).thenReturn(marksa);
        when(offices.getAllOffice()).thenReturn(List.of(krilova, marksa));
        when(papers.getAllPapers()).thenReturn(List.of(literal, density, other));
    }

    @ParameterizedTest
    @CsvSource({"/, /papers", "/papers, /papers", "/papersKrilova, /papersKrilova", "/papersMarksa, /papersMarksa"})
    void publicRoutesRenderLiveCatalogueWithoutLab(String path, String action) throws Exception {
        String html = mvc.perform(get(path)).andExpect(status().isOk()).andExpect(view().name("papers/v2/index"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("action=\"" + action + "\"", "data-live-search=\"true\"",
                        "data-catalogue-url=\"/api/papers\"", "data-catalogue-interval=\"300000\"",
                        "paperStockRow", "data-clear-search=\"name\"", "shakti-professor.png")
                .doesNotContain("/lab/papers-v2", "data-edit-paper", "pv2-csrf", "Локальный предпросмотр");
        assertThat(html).doesNotContain("data-paper-create", "data-paper-delete", "data-paper-journal", "operations.js");
        assertThat(html.contains("data-paper-id=\"1\"")).isEqualTo(!path.equals("/papersMarksa"));
        assertThat(html.contains("data-paper-id=\"2\"")).isEqualTo(!path.equals("/papersKrilova"));
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    @Test
    void bookmarkKeepsLiteralNumericSearchAndLinksKeepThatMeaning() throws Exception {
        String html = mvc.perform(get("/searchPapers").param("name", "мел-300").param("sort", "1"))
                .andExpect(status().isOk()).andExpect(model().attribute("allPapers", List.of(literal)))
                .andExpect(model().attribute("legacySearch", true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("Поиск по названию</label>", "name=\"searchMode\" value=\"v2\"",
                        "searchMode=legacy", "Мёл 300 &lt;пробник&gt;").doesNotContain("<пробник>");
        mvc.perform(get("/papersKrilova").param("name", "мел 300").param("searchMode", "legacy"))
                .andExpect(model().attribute("allPapers", List.of(literal)));
        mvc.perform(get("/searchPapers").param("name", "300 МЁЛ").param("searchMode", "v2")
                        .param("officeId", "2").param("cell", "Б-1").param("sort", "4"))
                .andExpect(model().attribute("allPapers", List.of(density)));
    }

    @Test
    void v2BranchFallbackFiltersThenSortsAndKeepsHiddenRowsForLiveSearch() throws Exception {
        mvc.perform(get("/papersMarksa").param("name", "0300 мел").param("sort", "2"))
                .andExpect(model().attribute("allPapers", List.of(density, other)));
        String html = mvc.perform(get("/papersMarksa").param("name", "0300 мел").param("cell", "Б-2"))
                .andExpect(model().attribute("allPapers", List.of(other)))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).containsPattern("<tr[^>]*(?:hidden[^>]*data-paper-id=\"2\"|data-paper-id=\"2\"[^>]*hidden)")
                .contains("Мелованная &lt;лист&gt;", "name=\"officeId\" value=\"2\"");
        mvc.perform(get("/papers").param("name", "301")).andExpect(model().attribute("allPapers", List.of()));
    }

    @ParameterizedTest
    @CsvSource({"/papers, sort, -1", "/papers, sort, 5", "/papers, sort, xyz", "/papers, sort, ''",
            "/searchPapers, sort, 9", "/papers, officeId, 3", "/papers, officeId, NaN",
            "/papersKrilova, officeId, 2", "/papersMarksa, searchMode, unknown"})
    void invalidParametersFailBeforeReadingInventory(String path, String param, String value) throws Exception {
        mvc.perform(get(path).param(param, value)).andExpect(status().isBadRequest());
        verifyNoInteractions(papers, offices, writes);
    }

    @Test
    void missingLegacyArgumentsAndAmbiguousParametersReturnBadRequest() throws Exception {
        mvc.perform(get("/searchPapers").param("sort", "1")).andExpect(status().isBadRequest());
        mvc.perform(get("/searchPapers").param("name", "мел")).andExpect(status().isBadRequest());
        mvc.perform(get("/papers").param("sort", "1", "4")).andExpect(status().isBadRequest());
        verifyNoInteractions(papers, offices, writes);
    }

    @Test
    void onlyAdminReceivesEditorAndCsrfAndExistingCreationLinksStillResolve() throws Exception {
        String admin = mvc.perform(get("/papersMarksa").with(TestAccounts.login(users, "ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(admin).contains("data-edit-paper", "data-api=\"/api/papers-v2\"", "name=\"pv2-csrf\"",
                "value=\"2\">Маркса</option>", "name=\"_csrf\"", "href=\"/addNewPaperMarksa\"",
                "action=\"/savePaper?catalogueAction=create\"", "data-paper-journal", "operations.js")
                .containsPattern("<option[^>]*value=\"2\"[^>]*selected[^>]*>Маркса")
                .doesNotContain("data-paper-menu-toggle", "data-paper-delete", "id=\"paperDelete\"");
        String superAdmin = mvc.perform(get("/papers").with(TestAccounts.login(users, "SUPER_ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(superAdmin).contains("data-paper-journal", "data-paper-delete", "name=\"pv2-csrf\"",
                        "href=\"/updatePaper?paperID=1\"",
                        "action=\"/deletePaper?catalogueAction=delete\"", "name=\"_csrf\"",
                        "popovertarget=\"paperRowActions-1\"", "popover=\"auto\"", "id=\"paperRowActions-1\"")
                .doesNotContain("data-edit-paper", "data-paper-create", "id=\"paperCreate\"");
        mvc.perform(get("/addNewPaper").with(TestAccounts.login(users, "ADMIN")))
                .andExpect(view().name("papers/paper-add"));
        mvc.perform(get("/addNewPaperMarksa").with(TestAccounts.login(users, "ADMIN")))
                .andExpect(view().name("papers/paper-add-marksa"));
        when(papers.getPaper(1)).thenReturn(literal);
        mvc.perform(get("/updatePaper").param("paperID", "1").with(TestAccounts.login(users, "SUPER_ADMIN")))
                .andExpect(view().name("papers/paper-editing"));
    }

    @Test
    void invalidViewModeFailsStartup() {
        new ApplicationContextRunner().withUserConfiguration(PaperController.class, PaperWritePolicy.class)
                .withBean(PaperService.class, () -> mock(PaperService.class))
                .withBean(OfficeService.class, () -> mock(OfficeService.class))
                .withBean(PaperWriteService.class, () -> mock(PaperWriteService.class))
                .withPropertyValues("ape.papers.view-mode=unknown")
                .run(application -> assertThat(application).hasFailed().getFailure()
                        .hasStackTraceContaining("ape.papers.view-mode must be legacy or v2"));
    }

    private static Office office(int id, String name) {
        var office = new Office();
        office.setId(id);
        office.setOffice(name);
        return office;
    }

    private static Paper paper(int id, String name, String cell, int density, Office office) {
        var paper = new Paper();
        paper.setId(id);
        paper.setName(name);
        paper.setCell(cell);
        paper.setDensity(density);
        paper.setDateOfChanges(new Date(id * 1000L));
        paper.setOfficePaper(office);
        return paper;
    }
}
