package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorService;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PaperRestController.class, PaperController.class, PaperEditorController.class}, properties = {
        "spring.config.location=optional:classpath:/paper-logs-access-test-no-config/",
        "ape.papers.write-mode=legacy",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-paper-logs-access-key"
})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PaperLogsAccessMvcTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository userRepository;
    @MockBean PaperService paperService;
    @MockBean PaperLogsService paperLogsService;
    @MockBean OfficeService officeService;
    @MockBean PaperWriteService paperWriteService;
    @MockBean PaperEditorService paperEditorService;

    @Test
    void protectedEditorIsDisabledByDefaultForAnAuthorizedUser() throws Exception {
        mvc.perform(put("/api/papers-v2/1").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(paperEditorService);
    }

    @BeforeEach
    void isolatedContext() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
        reset(paperLogsService, paperService, officeService, userRepository, paperWriteService);
        when(paperLogsService.getAllPaperLogs()).thenReturn(List.of(new PaperLogs()));
        when(paperService.getAllPapers()).thenReturn(List.of());
        var office = new Office();
        office.setId(1);
        office.setPaperList(new java.util.ArrayList<>());
        when(officeService.getOffice(org.mockito.ArgumentMatchers.anyInt())).thenReturn(office);
    }

    static Stream<Arguments> deniedRoles() {
        return Stream.of(Arguments.of("anonymous", null), Arguments.of("ROLE_USER", "ROLE_USER"));
    }

    @ParameterizedTest(name = "journal API denies {0}")
    @MethodSource("deniedRoles")
    void journalApiDeniesAnonymousAndOrdinaryUser(String label, String role) throws Exception {
        RequestPostProcessor principal = role == null ? request -> request : authenticated(role);
        var result = mvc.perform(get("/api/paperLogs").with(principal).accept(MediaType.APPLICATION_JSON));
        if (role == null) result.andExpect(status().is3xxRedirection());
        else result.andExpect(status().isForbidden());
        verify(paperLogsService, never()).getAllPaperLogs();
    }

    @Test
    void journalApiAllowsAdmin() throws Exception {
        mvc.perform(get("/api/paperLogs").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isOk());
        verify(paperLogsService).getAllPaperLogs();
    }

    @Test
    void journalApiAllowsSuperAdmin() throws Exception {
        mvc.perform(get("/api/paperLogs").with(authenticated("ROLE_SUPER_ADMIN")))
                .andExpect(status().isOk());
        verify(paperLogsService).getAllPaperLogs();
    }

    @Test
    void journalHtmlFallbackUsesTheSameRolesAndEscapesHistoricalText() throws Exception {
        var entry = new PaperLogs();
        entry.setPaperOld("До<br><img src=x>");
        entry.setPaperUpdate("<b>После</b>");
        when(paperLogsService.getAllPaperLogs()).thenReturn(List.of(entry));
        mvc.perform(get("/api/paperLogs").param("view", "page")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/api/paperLogs").param("view", "page").with(authenticated("ROLE_USER")))
                .andExpect(status().isForbidden());
        verify(paperLogsService, never()).getAllPaperLogs();
        for (String role : List.of("ROLE_ADMIN", "ROLE_SUPER_ADMIN")) {
            String html = mvc.perform(get("/api/paperLogs").param("view", "page").with(authenticated(role)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(html).contains("Журнал операций", "До\n&lt;img src=x&gt;", "&lt;b&gt;После&lt;/b&gt;")
                    .doesNotContain("<img src=x>", "<b>После</b>", "<script");
        }
    }

    @Test
    void journalApiAllowsCombinedRoles() throws Exception {
        mvc.perform(get("/api/paperLogs").with(authenticated("ROLE_USER", "ROLE_MANAGER", "ROLE_ADMIN")))
                .andExpect(status().isOk());
        verify(paperLogsService).getAllPaperLogs();
    }

    @ParameterizedTest(name = "journal button on {0}")
    @MethodSource("publicPaperPages")
    void publicPaperPagesKeepJournalButtonOnlyForAllowedRoles(String path) throws Exception {
        String userHtml = mvc.perform(get(path).with(authenticated("ROLE_USER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(userHtml).doesNotContain("class=\"col-auto btn btn-light paper-logs\"");

        String adminHtml = mvc.perform(get(path).with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(adminHtml).contains("class=\"col-auto btn btn-light paper-logs\"");
    }

    static Stream<String> publicPaperPages() {
        return Stream.of("/", "/papers", "/papersKrilova", "/papersMarksa");
    }

    @ParameterizedTest
    @MethodSource("publicPaperPages")
    void anonymousPaperPagesRemainPublic(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    @Test
    void publicSearchPageKeepsGetAndHeadAccess() throws Exception {
        mvc.perform(get("/searchPapers").param("name", "paper").param("sort", "0"))
                .andExpect(status().isOk());
        mvc.perform(head("/searchPapers").param("name", "paper").param("sort", "0"))
                .andExpect(status().isOk());
    }

    @Test
    void publicCatalogueSuppliesAllSynchronizationFieldsWithoutEditorVersion() throws Exception {
        var office = new Office();
        office.setId(2);
        office.setOffice("Маркса");
        var paper = new Paper();
        paper.setId(21);
        paper.setName("Мелованная <b>");
        paper.setCell("Б-01");
        paper.setDensity(300);
        paper.setWidth(660);
        paper.setHeight(960);
        paper.setSheets(19);
        paper.setDateOfChanges(Date.from(Instant.parse("2025-01-01T10:00:00Z")));
        paper.setOfficePaper(office);
        paper.setVersion(7L);
        when(paperService.getAllPapers()).thenReturn(List.of(paper));

        mvc.perform(get("/api/papers").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(21))
                .andExpect(jsonPath("$[0].name").value("Мелованная <b>"))
                .andExpect(jsonPath("$[0].cell").value("Б-01"))
                .andExpect(jsonPath("$[0].density").value(300))
                .andExpect(jsonPath("$[0].width").value(660))
                .andExpect(jsonPath("$[0].height").value(960))
                .andExpect(jsonPath("$[0].sheets").value(19))
                .andExpect(jsonPath("$[0].dateOfChanges").exists())
                .andExpect(jsonPath("$[0].officePaper.id").value(2))
                .andExpect(jsonPath("$[0].officePaper.office").value("Маркса"))
                .andExpect(jsonPath("$[0].version").doesNotExist());
        verifyNoInteractions(paperWriteService);
    }

    @Test
    void paperAdministrationUsesSeparateAuthoritiesAndMethods() throws Exception {
        mvc.perform(get("/addNewPaper").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isOk());
        mvc.perform(get("/addNewPaper").with(authenticated("ROLE_SUPER_ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(savePaperForm().with(authenticated("ROLE_USER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(deletePaperForm().with(authenticated("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(officeService, paperService, paperLogsService, paperWriteService);

        mvc.perform(savePaperForm().with(authenticated("ROLE_ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/papersKrilova"));
        verify(paperWriteService).create(new PaperFields("A1", "Paper", 300, 324, 487, 1), 1, 1);

        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/"));
        verify(paperWriteService).delete(1);
    }

    @Test
    void paperFormsRequireCsrfEvenForAuthorizedRoles() throws Exception {
        mvc.perform(savePaperForm().with(authenticated("ROLE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(savePaperForm().with(authenticated("ROLE_ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(officeService, paperService, paperLogsService, paperWriteService);
    }

    private static MockHttpServletRequestBuilder savePaperForm() {
        return post("/savePaper").param("addSheets", "1").param("title", "Добавление")
                .param("officeid", "1").param("cell", "A1").param("name", "Paper")
                .param("density", "300").param("width", "324").param("height", "487").param("sheets", "1");
    }

    private static MockHttpServletRequestBuilder deletePaperForm() {
        return post("/deletePaper").param("paperID", "1");
    }

    private static final PaperFields EDIT = new PaperFields("A2", "New paper", 300, 324, 487, 2);
    private static final String JSON = """
            {"id":1,"cell":"A2","name":"New paper","density":"300","width":"324","height":"487",
             "sheets":%s,"officePaper":{"id":"2","office":"Untrusted"},"dateOfChanges":"untrusted"}
            """;

    @ParameterizedTest
    @ValueSource(strings = {"2", "\"2\"", "\"\""})
    void adminCanUpdatePaperWithLegacyJsonAndCsrf(String deltaJson) throws Exception {
        int delta = deltaJson.equals("\"\"") ? 0 : 2;
        when(paperWriteService.update(1, EDIT, delta)).thenReturn(new PaperWriteResult(1, "A2", "New paper",
                300, 324, 487, 20 + delta, Instant.EPOCH, new PaperWriteResult.OfficeView(2, "Маркса")));

        mvc.perform(put("/api/papers").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.formatted(deltaJson)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("New paper"))
                .andExpect(jsonPath("$.sheets").value(20 + delta))
                .andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.officePaper.office").value("Маркса"));
        verify(paperWriteService).update(1, EDIT, delta);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "1.5", "1e2", "\"1.0\"", "\"1e2\"", "true", "2147483648", "\"-2147483649\""})
    void invalidDeltasNeverReachTheWriteService(String deltaJson) throws Exception {
        mvc.perform(put("/api/papers").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.formatted(deltaJson)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(paperWriteService);
    }

    static Stream<String> invalidPaperJson() {
        String valid = JSON.formatted("0");
        return Stream.of(valid.replace("\"sheets\":0,", ""),
                valid.replace("\"id\":1", "\"id\":0"),
                valid.replace("\"id\":\"2\"", "\"id\":\"0\""),
                valid.replace("\"cell\":\"A2\"", "\"cell\":23"),
                valid.replace("\"name\":\"New paper\"", "\"name\":\"   \""),
                valid.replace("\"width\":\"324\"", "\"width\":0"));
    }

    @ParameterizedTest
    @MethodSource("invalidPaperJson")
    void invalidPaperFieldsNeverReachTheWriteService(String body) throws Exception {
        mvc.perform(put("/api/papers").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(paperWriteService);
    }

    @Test
    void putKeepsRoleAndCsrfRequirementsAndAllowsCombinedRoles() throws Exception {
        var request = put("/api/papers").contentType(MediaType.APPLICATION_JSON).content(JSON.formatted("0"));
        mvc.perform(request.with(authenticated("ROLE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(request.with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(put("/api/papers").contentType(MediaType.APPLICATION_JSON).content(JSON.formatted("0"))
                        .with(authenticated("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(paperWriteService);

        mvc.perform(put("/api/papers").contentType(MediaType.APPLICATION_JSON).content(JSON.formatted("0"))
                        .with(authenticated("ROLE_ADMIN", "ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isOk());
        verify(paperWriteService).update(1, EDIT, 0);
    }

    @Test
    void legacyPostUsesOnlyTheDeltaWhenUpdating() throws Exception {
        mvc.perform(post("/savePaper").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .param("id", "1").param("officeid", "2").param("cell", "A2").param("name", "New paper")
                        .param("density", "300").param("width", "324").param("height", "487")
                        .param("sheets", "-1").param("addSheets", "-4"))
                .andExpect(redirectedUrl("/papersMarksa"));
        verify(paperWriteService).update(1, EDIT, -4);
    }

    @Test
    void formReopensAtTheSubmittedOfficeWithDomainError() throws Exception {
        when(paperWriteService.update(1, EDIT, 1)).thenThrow(
                new PaperWriteException(PaperWriteException.Reason.UNTRACKED_STOCK, "Нужна нулевая дельта"));
        String html = mvc.perform(post("/savePaper").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .param("id", "1").param("officeid", "2").param("cell", "A2").param("name", "New paper")
                        .param("density", "300").param("width", "324").param("height", "487")
                        .param("sheets", "20").param("addSheets", "1"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.view()
                        .name("papers/paper-add-marksa"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(html).contains("Нужна нулевая дельта", "New paper", "value=\"2\" selected=\"selected\"");
    }

    @Test
    void postWithOutOfRangeDeltaDoesNotWrite() throws Exception {
        mvc.perform(post("/savePaper").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .param("officeid", "2").param("cell", "A2").param("name", "New paper")
                        .param("density", "300").param("width", "324").param("height", "487")
                        .param("sheets", "20").param("addSheets", "2147483648"))
                .andExpect(status().isOk());
        verifyNoInteractions(paperWriteService);
    }

    @Test
    void apiMapsBusinessAndLockFailures() throws Exception {
        when(paperWriteService.update(1, EDIT, 1)).thenThrow(
                new PaperWriteException(PaperWriteException.Reason.STOCK_OVERFLOW, "Слишком большой остаток"));
        mvc.perform(put("/api/papers").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.formatted("1")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("STOCK_OVERFLOW"))
                .andExpect(jsonPath("$.field").value("sheets"));

        doThrow(new org.springframework.dao.CannotAcquireLockException("internal database detail"))
                .when(paperWriteService).delete(1);
        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAPER_LOCK_CONFLICT"));
    }

    private RequestPostProcessor authenticated(String... roles) {
        var account = TestAccounts.account(1, "actor", String.join(",", roles));
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(account));
        return user(new com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails(account));
    }
}
