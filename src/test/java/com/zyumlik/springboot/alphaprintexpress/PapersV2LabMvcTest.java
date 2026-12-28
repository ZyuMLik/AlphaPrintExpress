package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = PapersV2LabController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
        properties = {
                "spring.config.location=optional:classpath:/papers-v2-lab-mvc-no-config/",
                "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
        })
@Import({PapersV2LabController.class, PapersV2Lab.Access.class})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PapersV2LabMvcTest {
    private static final String PREVIEW = "/lab/papers-v2";
    private static final Pattern STOCK_BODY = Pattern.compile("<tbody id=\"stock\">(.*?)</tbody>", Pattern.DOTALL);
    private static final Pattern TABLE_ROW = Pattern.compile("<tr\\b([^>]*)>(.*?)</tr>", Pattern.DOTALL);
    private static final Pattern HIDDEN_ROW = Pattern.compile("\\shidden(?=\\s|=|$)");
    private static final Pattern PAPER_ID = Pattern.compile("data-paper-id=\"(\\d+)\"");
    private static final Pattern TABLE_CELL = Pattern.compile("<td\\b[^>]*>(.*?)</td>", Pattern.DOTALL);
    private static final Pattern STOCK_BADGE = Pattern.compile("<span class=\"([^\"]+)\"");

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean PaperService paperService;
    @MockBean OfficeService officeService;

    @BeforeEach
    void verifyIsolation() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
    }

    @Test
    void fullCatalogueRendersThePaperServiceRowsWithExistingUnitsAndStockStates() throws Exception {
        var krilova = office(1, "Крылова");
        var marksa = office(2, "Маркса");
        var untracked = paper(11, "А / №3 [верх] <b>A-01</b>", "<script>ПЛАСТИК</script>", -1, krilova, 2);
        var empty = paper(12, "А-02", "Офсетная", 0, krilova, 4);
        var otherUntracked = paper(13, "А-02", "Офсетная", -9, krilova, 2);
        var low = paper(21, "B-01", "Дизайнерская бумага с тиснением и двусторонней фактурой цвета слоновой кости",
                19, marksa, 5);
        var normal = paper(22, "B-02", "Мелованная", 20, marksa, 1);
        var available = paper(23, "B-03", "Картон", 250, marksa, 5);
        var withoutOffice = paper(31, "Резерв & /", "Калька", 42, null, null);
        when(paperService.getAllPapers()).thenReturn(
                List.of(untracked, normal, available, otherUntracked, empty, low, withoutOffice));

        String html = assertInventory(get(PREVIEW),
                List.of(available, low, empty, untracked, otherUntracked, normal, withoutOffice));
        assertThat(html).contains("&lt;b&gt;A-01&lt;/b&gt;", "&lt;script&gt;ПЛАСТИК&lt;/script&gt;",
                "Резерв &amp; /", "Локальный предпросмотр",
                "href=\"/lab/papers-v2?officeId=1\"", "href=\"/lab/papers-v2?officeId=2\"",
                "action=\"/lab/papers-v2\"", "data-live-search=\"true\"", "type=\"submit\"",
                "data-density=\"111\"", "data-width=\"649\"", "data-height=\"971\"", "data-sheets=\"-1\"")
                .doesNotContain("name=\"officeId\"", "name=\"sort\"", "Применить", "<select")
                .doesNotContain("<script>ПЛАСТИК</script>", "<b>A-01</b>", "демонстрационные данные");
        verify(paperService).getAllPapers();
        verifyNoInteractions(officeService);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void branchRendersOnlyTheSelectedOfficeRows(int officeId) throws Exception {
        var office = office(officeId, officeId == 1 ? "Крылова" : "Маркса");
        int firstId = officeId * 10 + 1;
        var newest = paper(firstId, "А-01", "Мелованная", 25, office, 4);
        var oldest = paper(firstId + 1, "А-01", "Мелованная", 30, office, 1);
        var sameDate = paper(firstId + 2, "Б-02", "Пластик", 19, office, 4);
        office.setPaperList(List.of(sameDate, oldest, newest));
        when(officeService.getOffice(officeId)).thenReturn(office);

        String html = assertInventory(get(PREVIEW).param("officeId", Integer.toString(officeId)),
                List.of(sameDate, newest, oldest));
        assertThat(html).contains(
                "href=\"/lab/papers-v2?officeId=" + officeId + "\" aria-current=\"page\"");
        verify(officeService).getOffice(officeId);
        verifyNoInteractions(paperService);
    }

    @Test
    void emptyOfficeRendersAnEmptyTable() throws Exception {
        var office = office(1, "Крылова");
        office.setPaperList(List.of());
        when(officeService.getOffice(1)).thenReturn(office);

        String html = assertInventory(get(PREVIEW).param("officeId", "1"), List.of());
        assertThat(html).contains("По вашему запросу ничего не найдено");
    }

    @Test
    void nameAndCellFiltersCombineWithinTheSelectedOffice() throws Exception {
        var krilova = office(1, "Крылова");
        var match = paper(11, "Ряд А-01 / верх", "Плотная Мёлованная", 10, krilova, 1);
        var otherCell = paper(12, "Ряд А-02 / верх", "Мелованная плотная", 20, krilova, 2);
        var otherName = paper(13, "Ряд А-01 / низ", "Офсетная плотная", 30, krilova, 3);
        krilova.setPaperList(List.of(match, otherCell, otherName));
        when(officeService.getOffice(1)).thenReturn(krilova);

        assertInventory(get(PREVIEW).param("officeId", "1")
                .param("name", "  МЕЛОВАННАЯ--ПЛОТНАЯ ").param("cell", " а-01 "), List.of(match));
        assertInventory(get(PREVIEW).param("officeId", "1").param("name", "плотная МЁЛОВАННАЯ"),
                List.of(otherCell, match));
        assertInventory(get(PREVIEW).param("officeId", "1").param("cell", "А-01"),
                List.of(otherName, match));
        verifyNoInteractions(paperService);
    }

    @Test
    void blankFiltersLeaveTheWholeCatalogueInDateOrder() throws Exception {
        var oldest = paper(11, "А-01", "Офсетная", 10, null, 1);
        var newest = paper(12, "Б-02", "Мелованная", 20, null, 2);
        when(paperService.getAllPapers()).thenReturn(List.of(oldest, newest));

        assertInventory(get(PREVIEW).param("name", " \t ").param("cell", " \t "), List.of(newest, oldest));
        verify(paperService).getAllPapers();
        verifyNoInteractions(officeService);
    }

    @Test
    void numericTokensMatchExactDensityAlongsideNameAndCell() throws Exception {
        var match = paper(11, "А-01", "Мёлованная", 100, null, 1);
        match.setDensity(300);
        var wrongCell = paper(12, "А-02", "Мелованная", 20, null, 2);
        wrongCell.setDensity(300);
        var misleadingName = paper(13, "А-01", "Мелованная 300", 300, null, 3);
        misleadingName.setDensity(1000);
        var thin = paper(14, "А-01", "Калька", 20, null, 4);
        thin.setDensity(100);
        when(paperService.getAllPapers()).thenReturn(List.of(match, wrongCell, misleadingName, thin));

        assertInventory(get(PREVIEW).param("name", "мел 300"), List.of(wrongCell, match));
        String html = assertInventory(get(PREVIEW).param("name", "300 МЁЛ").param("cell", "а-01"), List.of(match));
        assertThat(html).containsPattern("<tr[^>]*data-paper-id=\"12\"[^>]*>") // Client can clear or edit the GET query.
                .containsPattern("<tr[^>]*data-paper-id=\"13\"[^>]*>");
        assertInventory(get(PREVIEW).param("name", "100"), List.of(thin));
    }

    @ParameterizedTest
    @CsvSource({"0, 0, 1, 2", "1, 1, 2, 0", "2, 0, 2, 1", "3, 2, 1, 0", "4, 2, 0, 1"})
    void eachSortOrdersOnlyTheFilteredRows(int sort, int first, int second, int third) throws Exception {
        var gamma = paper(11, "А-01", "Бумага Гамма", 20, null, 3);
        gamma.setDensity(100);
        var alpha = paper(12, "А-03", "Бумага Альфа", 9, null, 2);
        alpha.setDensity(200);
        var beta = paper(13, "А-02", "Бумага Бета", -1, null, 1);
        beta.setDensity(90);
        var wrongName = paper(14, "А-04", "Картон", 0, null, 5);
        var wrongCell = paper(15, "Б-01", "Бумага", 50, null, 4);
        when(paperService.getAllPapers()).thenReturn(List.of(beta, wrongCell, gamma, wrongName, alpha));
        List<Paper> matches = List.of(gamma, alpha, beta);

        String html = assertInventory(get(PREVIEW).param("name", "бумага").param("cell", "а-")
                .param("sort", Integer.toString(sort)),
                List.of(matches.get(first), matches.get(second), matches.get(third)));
        assertThat(html).contains("type=\"hidden\" name=\"sort\" value=\"" + sort + "\"");
        verifyNoInteractions(officeService);
    }

    @Test
    void branchTabsCarryTheSearchAndSortAndSavedUrlRestoresThem() throws Exception {
        var krilova = office(1, "Крылова");
        var marksa = office(2, "Маркса");
        var krilovaPaper = paper(11, "А-01 + &", "Бумага Мёл +", 10, krilova, 1);
        var marksaPaper = paper(21, "А-01 + &", "Бумага Мел +", 20, marksa, 2);
        krilova.setPaperList(List.of(krilovaPaper));
        marksa.setPaperList(List.of(marksaPaper));
        when(officeService.getOffice(1)).thenReturn(krilova);
        when(officeService.getOffice(2)).thenReturn(marksa);
        when(paperService.getAllPapers()).thenReturn(List.of(marksaPaper, krilovaPaper));
        String name = "МЁЛ--бумага +";
        String cell = "а-01 + &";
        String query = "name=" + UriUtils.encode(name, StandardCharsets.UTF_8)
                + "&cell=" + UriUtils.encode(cell, StandardCharsets.UTF_8) + "&sort=3";
        URI saved = URI.create(PREVIEW + "?officeId=1&" + query);

        String html = assertInventory(get(saved), List.of(krilovaPaper));
        assertThat(html).containsPattern("method=\"get\"\\s+action=\"/lab/papers-v2\"")
                .contains("name=\"officeId\" value=\"1\"", "value=\"МЁЛ--бумага +\"",
                "value=\"а-01 + &amp;\"", "type=\"hidden\" name=\"sort\" value=\"3\"",
                "id=\"paperSearch\" name=\"name\" type=\"search\"", "id=\"cellSearch\" name=\"cell\" type=\"search\"",
                "class=\"pv2-search-submit\" type=\"submit\"",
                "type=\"button\" data-clear-search=\"name\" hidden", "type=\"button\" data-clear-search=\"cell\" hidden")
                .doesNotContain("disabled=\"disabled\"");
        List<String> tabs = officeTabHrefs(html);
        assertThat(tabs).containsExactly(saved.toString(), PREVIEW + "?officeId=2&" + query, PREVIEW + "?" + query);
        assertInventory(get(URI.create(tabs.get(1))), List.of(marksaPaper));
        assertInventory(get(URI.create(tabs.get(2))), List.of(krilovaPaper, marksaPaper));
        assertThat(assertInventory(get(saved), List.of(krilovaPaper))).isEqualTo(html);
    }

    @Test
    void searchWithNoMatchesRendersTheEmptyStateAndKeepsTheQuery() throws Exception {
        when(paperService.getAllPapers()).thenReturn(List.of(paper(11, "А-01", "Мелованная", 20, null, 1)));

        assertThat(assertInventory(get(PREVIEW).param("name", "Мелованная").param("cell", "Б-02"), List.of()))
                .contains("role=\"status\">По вашему запросу ничего не найдено", "value=\"Б-02\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "3", "krilova", "2147483648"})
    void invalidOfficeIsRejectedBeforeReadingTheInventory(String officeId) throws Exception {
        mvc.perform(get(PREVIEW).param("officeId", officeId).param("sort", "2")).andExpect(status().isBadRequest());
        verifyNoInteractions(paperService, officeService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "5", "2147483647", "2147483648", "name"})
    void invalidSortIsRejectedBeforeReadingTheInventory(String sort) throws Exception {
        mvc.perform(get(PREVIEW).param("sort", sort)).andExpect(status().isBadRequest());
        mvc.perform(get(PREVIEW).param("officeId", "1").param("sort", sort)).andExpect(status().isBadRequest());
        mvc.perform(head(PREVIEW).param("sort", sort)).andExpect(status().isBadRequest());
        verifyNoInteractions(paperService, officeService);
    }

    @Test
    void labAllowsReadOnlyPreviewAndStaticResources() throws Exception {
        when(paperService.getAllPapers()).thenReturn(List.of());
        mvc.perform(head(PREVIEW)).andExpect(status().isOk());
        mvc.perform(get("/css/papers-v2.css")).andExpect(status().isOk());
        mvc.perform(post(PREVIEW)).andExpect(status().isForbidden());
        mvc.perform(post(PREVIEW).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/savePaper").with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/papers")).andExpect(status().isForbidden());
    }

    @Test
    void untrackedAndLowStockUseGreyAndAmberStyles() throws Exception {
        String css = html(mvc.perform(get("/css/papers-v2.css")).andExpect(status().isOk()).andReturn());
        assertThat(css).contains("--stock-untracked-bg: #e9edf3;", "--stock-low-bg: #fff0cc;")
                .containsPattern("(?s)\\.pv2-stock-untracked\\s*\\{[^}]*background: var\\(--stock-untracked-bg\\)")
                .containsPattern("(?s)\\.pv2-stock-low\\s*\\{[^}]*background: var\\(--stock-low-bg\\)");
    }

    @Test
    void jdbcUrlUsesTheFixedLoopbackHostAndLabCatalog() {
        assertThat(PapersV2Lab.jdbcUrl(null)).startsWith("jdbc:mysql://127.0.0.1:3306/ape_local?");
        assertThat(PapersV2Lab.jdbcUrl("13306")).startsWith("jdbc:mysql://127.0.0.1:13306/ape_local?");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "mysql.example", "3306/other", "3306?user=root"})
    void jdbcUrlRejectsInvalidPortsAndUrlOverrides(String port) {
        assertThatThrownBy(() -> PapersV2Lab.jdbcUrl(port)).isInstanceOf(IllegalArgumentException.class);
    }

    private String assertInventory(MockHttpServletRequestBuilder request, List<Paper> expectedOrder) throws Exception {
        List<PaperRow> expectedRows = expectedOrder.stream().map(PapersV2LabMvcTest::expectedRow).toList();
        List<Integer> expectedStock = expectedOrder.stream().map(Paper::getSheets).toList();
        MvcResult result = mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name("papers/v2/index"))
                .andReturn();

        var model = assertThat(result.getModelAndView().getModel().get("allPapers")).asInstanceOf(list(Paper.class));
        model.extracting(PapersV2LabMvcTest::expectedRow)
                .as("model rows in expected order").containsExactlyElementsOf(expectedRows);
        model.extracting(Paper::getSheets)
                .as("raw stock in the model").containsExactlyElementsOf(expectedStock);

        String html = html(result);
        var stockBody = STOCK_BODY.matcher(html);
        assertThat(stockBody.find()).as("rendered stock table").isTrue();
        List<PaperRow> renderedRows = TABLE_ROW.matcher(stockBody.group(1)).results()
                .filter(row -> !HIDDEN_ROW.matcher(row.group(1)).find())
                .map(PapersV2LabMvcTest::renderedRow).toList();
        assertThat(renderedRows).as("rendered rows by Paper ID and field values in expected order")
                .containsExactlyElementsOf(expectedRows);
        return html;
    }

    private static List<String> officeTabHrefs(String html) throws IOException {
        List<String> hrefs = new ArrayList<>();
        new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
            @Override
            public void handleStartTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
                if (tag == HTML.Tag.A && "pv2-tab".equals(attributes.getAttribute(HTML.Attribute.CLASS))) {
                    hrefs.add((String) attributes.getAttribute(HTML.Attribute.HREF));
                }
            }
        }, true);
        return hrefs;
    }

    private static String html(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static PaperRow expectedRow(Paper paper) {
        int sheets = paper.getSheets();
        String stockClasses = "pv2-remaining";
        if (sheets < 0) {
            stockClasses += " pv2-stock-untracked";
        } else if (sheets <= 19) {
            stockClasses += " pv2-stock-low";
        }
        String unit = paper.getName().toLowerCase(Locale.ROOT).contains("пластик") ? "мкн" : "г/м²";
        return new PaperRow(paper.getId(), List.of(paper.getCell(), paper.getName(), paper.getDensity() + " " + unit,
                paper.getWidth() + " × " + paper.getHeight() + " мм", sheets < 0 ? "Без учёта" : sheets + " л.",
                paper.getOfficePaper() == null ? "—" : paper.getOfficePaper().getOffice()), stockClasses);
    }

    private static PaperRow renderedRow(MatchResult row) {
        var id = PAPER_ID.matcher(row.group(1));
        assertThat(id.find()).as("row has a Paper ID").isTrue();
        List<String> cells = TABLE_CELL.matcher(row.group(2)).results().map(cell -> cell.group(1)).toList();
        assertThat(cells).as("columns of Paper %s", id.group(1)).hasSize(6);
        var badge = STOCK_BADGE.matcher(cells.get(4));
        assertThat(badge.find()).as("stock badge of Paper %s", id.group(1)).isTrue();
        List<String> text = cells.stream().map(cell -> HtmlUtils.htmlUnescape(cell.replaceAll("<[^>]*>", "").strip()))
                .toList();
        return new PaperRow(Integer.parseInt(id.group(1)), text, badge.group(1));
    }

    private record PaperRow(int id, List<String> cells, String stockClasses) {}

    private static Office office(int id, String name) {
        var office = new Office();
        office.setId(id);
        office.setOffice(name);
        return office;
    }

    private static Paper paper(int id, String cell, String name, int sheets, Office office, Integer dateOrder) {
        var paper = new Paper();
        paper.setId(id);
        paper.setCell(cell);
        paper.setName(name);
        paper.setSheets(sheets);
        paper.setDensity(100 + id);
        paper.setWidth(660 - id);
        paper.setHeight(960 + id);
        paper.setOfficePaper(office);
        paper.setDateOfChanges(dateOrder == null ? null : new Date(dateOrder * 1000L));
        return paper;
    }
}
