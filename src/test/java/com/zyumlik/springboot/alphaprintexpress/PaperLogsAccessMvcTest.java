package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PaperRestController.class, PaperController.class}, properties = {
        "spring.config.location=optional:classpath:/paper-logs-access-test-no-config/",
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

    @BeforeEach
    void isolatedContext() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
        reset(paperLogsService, paperService, officeService, userRepository);
        when(paperLogsService.getAllPaperLogs()).thenReturn(List.of(new PaperLogs()));
        when(paperService.getAllPapers()).thenReturn(List.of());
        var office = new Office();
        office.setId(1);
        office.setPaperList(new java.util.ArrayList<>());
        when(officeService.getOffice(org.mockito.ArgumentMatchers.anyInt())).thenReturn(office);
        when(paperLogsService.formationOfPaperLog(org.mockito.ArgumentMatchers.nullable(Paper.class),
                org.mockito.ArgumentMatchers.nullable(Paper.class))).thenReturn(new PaperLogs());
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
    void paperAdministrationUsesSeparateAuthoritiesAndMethods() throws Exception {
        mvc.perform(get("/addNewPaper").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isOk());
        mvc.perform(get("/addNewPaper").with(authenticated("ROLE_SUPER_ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(savePaperForm().with(authenticated("ROLE_USER")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(deletePaperForm().with(authenticated("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(officeService, paperService, paperLogsService);

        mvc.perform(savePaperForm().with(authenticated("ROLE_ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/papersKrilova"));
        verify(officeService).saveOffice(org.mockito.ArgumentMatchers.argThat(
                office -> office.getId() == 1 && office.getPaperList().size() == 1
                        && office.getPaperList().get(0).getSheets() == 2));

        Office deleteOffice = new Office();
        deleteOffice.setId(1);
        deleteOffice.setPaperList(new java.util.ArrayList<>());
        Paper existing = new Paper();
        existing.setId(1);
        existing.setOfficePaper(deleteOffice);
        when(paperService.getPaper(1)).thenReturn(existing);
        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/"));
        verify(officeService).saveOffice(org.mockito.ArgumentMatchers.same(deleteOffice));
        verify(paperService).deletePaper(1);
    }

    @Test
    void paperFormsRequireCsrfEvenForAuthorizedRoles() throws Exception {
        mvc.perform(savePaperForm().with(authenticated("ROLE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(savePaperForm().with(authenticated("ROLE_ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(deletePaperForm().with(authenticated("ROLE_SUPER_ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(officeService, paperService, paperLogsService);
    }

    private static MockHttpServletRequestBuilder savePaperForm() {
        return post("/savePaper").param("addSheets", "1").param("title", "Добавление")
                .param("officeid", "1").param("cell", "A1").param("name", "Paper")
                .param("density", "300").param("width", "324").param("height", "487").param("sheets", "1");
    }

    private static MockHttpServletRequestBuilder deletePaperForm() {
        return post("/deletePaper").param("paperID", "1");
    }

    @Test
    void adminCanUpdatePaperWithValidJsonAndCsrf() throws Exception {
        Office office = new Office();
        office.setId(1);
        office.setPaperList(new java.util.ArrayList<>());
        Paper existing = new Paper();
        existing.setId(1);
        existing.setCell("A1");
        existing.setName("Old paper");
        existing.setOfficePaper(office);
        when(paperService.getPaper(1)).thenReturn(existing);
        when(officeService.getOffice(1)).thenReturn(office);
        when(paperLogsService.formationOfPaperLog(org.mockito.ArgumentMatchers.any(Paper.class),
                org.mockito.ArgumentMatchers.any(Paper.class))).thenReturn(new PaperLogs());

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/papers")
                        .with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"cell\":\"A2\",\"name\":\"New paper\","
                                + "\"density\":300,\"width\":324,\"height\":487,\"sheets\":2,"
                                + "\"officePaper\":{\"id\":1}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New paper")).andExpect(jsonPath("$.sheets").value(2));
        verify(officeService).saveOffice(org.mockito.ArgumentMatchers.same(office));
        verify(paperLogsService).formationOfPaperLog(org.mockito.ArgumentMatchers.any(Paper.class),
                org.mockito.ArgumentMatchers.any(Paper.class));
    }

    private RequestPostProcessor authenticated(String... roles) {
        var account = TestAccounts.account(1, "actor", String.join(",", roles));
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(account));
        return user(new com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails(account));
    }
}
