package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = PapersV2RenderingTest.PreviewController.class, properties = {
        "spring.config.location=optional:classpath:/papers-v2-preview-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-papers-v2-preview-key"
})
@Import({SecurityConfig.class, PapersV2RenderingTest.PreviewController.class})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PapersV2RenderingTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean PaperService paperService;
    @MockBean UserRepository userRepository;

    @BeforeEach
    void setUpIsolatedInventory() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();

        Office krilova = office(1, "Крылова");
        Office marksa = office(2, "Маркса");
        when(paperService.getAllPapers()).thenReturn(List.of(
                paper("A-01", "Мелованная глянцевая", 115, 250, krilova),
                paper("A-02", "Мелованная матовая", 150, 19, krilova),
                paper("B-03", "Офсетная", 80, -1, krilova),
                paper("C-01", "Дизайнерская Ivory с тиснением, текстурная", 250, 20, krilova),
                paper("E-10", "Прозрачный ПЛАСТИК", 300, 0, marksa),
                paper("E-11", "Мелованная глянцевая", 300, -2, marksa),
                paper("E-13", "Бумага дизайнерская лён, белая", 240, 210, marksa)));
    }

    @Test
    void guestPreviewRendersNavigationAndApprovedShaktiContent() throws Exception {
        String html = render(get("/papers"));

        assertThat(html).contains(
                "class=\"papers-v2\" data-theme=\"base\"",
                "href=\"/css/papers-v2.css\"",
                "src=\"/js/papers-v2/ui.js\"",
                "src=\"/img/papers-v2/ape-logo.svg\"",
                "src=\"/img/papers-v2/shakti-professor.png\"",
                "src=\"/img/papers-v2/shakti-professor-full.png\"",
                "href=\"/login\"", "href=\"/addUser\"", "href=\"/prices\"", "href=\"/aboutCompany\"",
                "href=\"/calculatorCutting\"", "href=\"/plotterCircles\"",
                "href=\"/calculator/v2\"", "href=\"/calculatorPrices\"", "href=\"/calculatorPricesBrochures\"",
                "href=\"/papersKrilova\"", "href=\"/papersMarksa\"",
                "action=\"/searchPapers\"", "name=\"sort\" value=\"1\"",
                "aria-labelledby=\"shaktiTitle\"", "Факт от Шакти", "Профессор Шакти",
                "Она защищает глаз от царапин", "data-fact-fallback=\"SHK-042\"", ">Источник</a>",
                "data-fact-kind=\"loading\"", "Профессор подбирает интересный факт…",
                "src=\"/js/papers-v2/shakti-card.mjs\"", "data-fact-next", "data-fact-comment",
                "data-shakti-module=\"/js/papers-v2/shakti/rotation.mjs\"",
                "data-shakti-ordinary=\"/js/papers-v2/shakti/ordinary.v2.json\"",
                "data-shakti-special=\"/js/papers-v2/shakti/special.v2.json\"",
                "Семь раз отмерь, один раз напечатай. А потом дай коту проверить!")
                .doesNotContain("action=\"/logout\"", "href=\"/adminPanel\"",
                        "/css/bootstrap.css", "/js/blocks.js", "th:fragment=", "th:each=",
                        "shakti-lab/");
        assertThat(html).contains("href=\"/papers\" aria-current=\"page\"")
                .containsSubsequence("href=\"/calculator/v2\"", "href=\"/calculatorPrices\"");
        mvc.perform(head("/papers")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ordinary.json", "special.json", "rotation.mjs"})
    void draftLabAssetsHaveNoPublicRoute(String asset) throws Exception {
        mvc.perform(get("/js/papers-v2/shakti-lab/" + asset)).andExpect(status().isNotFound());
    }

    @Test
    void approvedShaktiAssetsUseTheApplicationContextPath() throws Exception {
        String html = render(get("/ape/papers").contextPath("/ape"));
        assertThat(html).contains(
                "src=\"/ape/js/papers-v2/shakti-card.mjs\"",
                "data-shakti-module=\"/ape/js/papers-v2/shakti/rotation.mjs\"",
                "data-shakti-ordinary=\"/ape/js/papers-v2/shakti/ordinary.v2.json\"",
                "data-shakti-special=\"/ape/js/papers-v2/shakti/special.v2.json\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"shakti-card.mjs", "shakti/rotation.mjs", "shakti/ordinary.v2.json", "shakti/special.v2.json"})
    void guestsCanFetchShaktiAssetsWithBrowserCompatibleContentTypes(String asset) throws Exception {
        String path = "/ape/js/papers-v2/" + asset;
        var response = mvc.perform(get(path).contextPath("/ape")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).isNotEmpty();
        var type = MediaType.parseMediaType(response.getContentType());
        if (asset.endsWith(".mjs")) {
            assertThat(type.getSubtype()).isEqualTo("javascript");
        } else {
            assertThat(type.isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
        }
        mvc.perform(head(path).contextPath("/ape")).andExpect(status().isOk());
    }

    @Test
    void authenticatedNavigationUsesTheExistingLogoutFormAndCsrf() throws Exception {
        var account = TestAccounts.account(1, "preview-user", "ROLE_USER");
        when(userRepository.findById(1L)).thenReturn(Optional.of(account));

        assertThat(render(get("/papers").with(user(new MyUserDetails(account)))))
                .contains("preview-user", "action=\"/logout\" method=\"post\"", "name=\"_csrf\"")
                .doesNotContain("href=\"/login\"", "href=\"/addUser\"", "href=\"/adminPanel\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_SUPER_ADMIN", "ROLE_USER"})
    void editorMarkupRequiresBothTheOptInAndTheAdminRole(String role) throws Exception {
        var account = TestAccounts.account(1, "preview-user", role);
        when(userRepository.findById(1L)).thenReturn(Optional.of(account));
        var principal = user(new MyUserDetails(account));

        assertThat(render(get("/papers").with(principal))).doesNotContain("id=\"paperEditor\"", "data-edit-paper");
        String html = render(get("/papers").param("editor", "true").with(principal));
        if (role.equals("ROLE_ADMIN")) {
            assertThat(html).contains("id=\"paperEditor\"", "data-edit-paper", "data-actor=\"1\"",
                    "data-api=\"/api/papers-v2\"", "name=\"pv2-csrf\"", "src=\"/js/papers-v2/editor.js\"",
                    "src=\"/js/request-feedback.js\"", "data-login-url=\"/login\"",
                    "Добавить / убавить", "Текущий остаток", "Закрыть с черновиком",
                    "class=\"pv2-editor-shakti\" aria-hidden=\"true\" hidden",
                    "src=\"/img/papers-v2/shakti-editor-peek.png\"",
                    "<option value=\"1\">Крылова</option>")
                    .doesNotContain("После изменения", "paperStockPreview", "data-editor-cancel");
            assertThat(html.indexOf("/js/request-feedback.js")).isLessThan(html.indexOf("/js/papers-v2/editor.js"));
        } else {
            assertThat(html).doesNotContain("id=\"paperEditor\"", "data-edit-paper", "name=\"pv2-csrf\"");
        }
    }

    @Test
    void guestCannotRenderEditorEvenWhenPreviewOptsIn() throws Exception {
        assertThat(render(get("/papers").param("editor", "true")))
                .doesNotContain("id=\"paperEditor\"", "data-edit-paper", "name=\"pv2-csrf\"");
    }

    @Test
    void inventoryUsesExistingUnitsAndAllThreeStockStates() throws Exception {
        String html = render(get("/papers"));

        assertThat(html).contains("Крылова", "Маркса", "115 г/м²", "300 мкн", "660 × 960 мм",
                "class=\"pv2-remaining pv2-stock-untracked\">Без учёта</span>",
                "class=\"pv2-remaining pv2-stock-low\">0 л.</span>",
                "class=\"pv2-remaining pv2-stock-low\">19 л.</span>",
                "class=\"pv2-remaining\">20 л.</span>",
                "class=\"pv2-remaining\">250 л.</span>")
                .doesNotContain(">-1 л.</span>", ">-2 л.</span>", "По вашему запросу ничего не найдено");
        assertThat(html.split("pv2-stock-untracked", -1)).hasSize(3);
    }

    @Test
    void inventoryEscapesNamesAndHandlesMissingOffice() throws Exception {
        when(paperService.getAllPapers()).thenReturn(List.of(
                paper("<b>A-01</b>", "<script>alert(1)</script>", 100, 10, null)));

        assertThat(render(get("/papers")))
                .contains("&lt;b&gt;A-01&lt;/b&gt;", "&lt;script&gt;alert(1)&lt;/script&gt;", "<td>—</td>")
                .doesNotContain("<b>A-01</b>", "<script>alert(1)</script>");
    }

    @Test
    void emptyInventoryKeepsTheTableAndShowsAnAccessibleMessage() throws Exception {
        when(paperService.getAllPapers()).thenReturn(List.of());

        assertThat(render(get("/papers"))).containsPattern("<tbody id=\"stock\">\\s*</tbody>")
                .contains("role=\"status\">По вашему запросу ничего не найдено");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/css/papers-v2.css", "/js/request-feedback.js", "/js/papers-v2/ui.js",
            "/js/papers-v2/editor.js", "/img/papers-v2/ape-logo.svg",
            "/img/papers-v2/shakti-professor.png", "/img/papers-v2/shakti-professor-full.png",
            "/img/papers-v2/shakti-editor-peek.png"})
    void approvedResourcesAreServedToGuests(String path) throws Exception {
        var response = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).isNotEmpty();
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    private String render(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name("papers/v2/index"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static Office office(int id, String name) {
        var office = new Office();
        office.setId(id);
        office.setOffice(name);
        return office;
    }

    private static Paper paper(String cell, String name, int density, int sheets, Office office) {
        var paper = new Paper();
        paper.setCell(cell);
        paper.setName(name);
        paper.setDensity(density);
        paper.setWidth(660);
        paper.setHeight(960);
        paper.setSheets(sheets);
        paper.setOfficePaper(office);
        return paper;
    }

    @Controller
    @TestComponent
    static class PreviewController {
        private final PaperService paperService;

        PreviewController(PaperService paperService) {
            this.paperService = paperService;
        }

        @GetMapping("/papers")
        String preview(@RequestParam(defaultValue = "false") boolean editor, Model model) {
            model.addAttribute("allPapers", paperService.getAllPapers());
            model.addAttribute("preview", true);
            model.addAttribute("paperEditorEnabled", editor);
            model.addAttribute("paperEditorOffices", List.of(office(1, "Крылова")));
            return "papers/v2/index";
        }
    }
}
