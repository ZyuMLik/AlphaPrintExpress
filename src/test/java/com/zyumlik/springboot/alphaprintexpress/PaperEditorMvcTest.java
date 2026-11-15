package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.PaperEditorActivation;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperEditorSnapshot;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository.SavedResponse;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = PaperEditorController.class, properties = {
        "spring.config.location=optional:classpath:/paper-editor-mvc-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-paper-editor-mvc-key",
        "ape.papers.write-mode=protected",
        "ape.papers.protected-editor.enabled=true",
        "ape.papers.protected-editor.legacy-writers-drained=true"
})
@Import(SecurityConfig.class)
class PaperEditorMvcTest {
    private static final String PATH = "/api/papers-v2/1";
    private static final UUID KEY = UUID.fromString("7138bc2a-4513-4b89-97ab-ab0001010203");
    private static final String STOCK = """
            {"expectedVersion":"7","delta":-4,"expectedOfficeId":1}
            """;
    private static final PaperEditorService.Command COMMAND = new PaperEditorService.Command(7, -4, 1, null);

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository users;
    @MockBean PaperEditorService editor;

    @BeforeEach
    void verifyIsolation() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
    }

    @Test
    void authorizedEditorReadsFreshSnapshotAndSendsStoredBytesAsTheResponse() throws Exception {
        when(editor.get(1)).thenReturn(new PaperEditorSnapshot(new PaperWriteResult(1, "A-01", "Бумага",
                300, 324, 487, 20, Instant.EPOCH, new PaperWriteResult.OfficeView(1, "Крылова")), "7"));
        byte[] result = "{\"paper\":{\"sheets\":16},\"version\":\"8\"}".getBytes(StandardCharsets.UTF_8);
        when(editor.update(1, KEY, COMMAND, PATH)).thenReturn(new SavedResponse(200, "application/json", result));
        mvc.perform(get(PATH).with(as("ROLE_ADMIN"))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.version").value("7")).andExpect(jsonPath("$.paper.sheets").value(20));
        mvc.perform(update(STOCK).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(result));
        verify(editor).update(1, KEY, COMMAND, PATH);
    }

    @Test
    void lostSessionInvalidCsrfAndInsufficientRolesDoNotReachTheService() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(update(STOCK)).andExpect(status().isForbidden());
        mvc.perform(update(STOCK).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(update(STOCK).with(as("ROLE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(update(STOCK).with(as("ROLE_ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        for (String role : new String[]{"ROLE_USER", "ROLE_SUPER_ADMIN"}) {
            mvc.perform(get(PATH).with(as(role))).andExpect(status().isForbidden());
            mvc.perform(update(STOCK).with(as(role)).with(csrf())).andExpect(status().isForbidden());
        }
        verifyNoInteractions(editor);
    }

    @Test
    void expiredSessionRejectsStaleCsrfForPaperWrites() throws Exception {
        when(editor.get(1)).thenReturn(new PaperEditorSnapshot(new PaperWriteResult(1, "A-01", "Бумага",
                300, 324, 487, 20, Instant.EPOCH, new PaperWriteResult.OfficeView(1, "Крылова")), "7"));

        MvcResult page = mvc.perform(get(PATH).with(as("ROLE_ADMIN"))).andExpect(status().isOk()).andReturn();
        MockHttpSession expired = (MockHttpSession) page.getRequest().getSession(false);
        var token = (org.springframework.security.web.csrf.CsrfToken)
                page.getRequest().getAttribute(org.springframework.security.web.csrf.CsrfToken.class.getName());
        assertThat(expired).isNotNull();
        assertThat(token).isNotNull();
        String csrfHeader = token.getHeaderName();
        String staleToken = token.getToken();
        expired.invalidate();

        mvc.perform(update(STOCK).session(expired).with(as("ROLE_ADMIN"))
                        .header(csrfHeader, staleToken))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/papers").session(expired).with(as("ROLE_ADMIN"))
                        .header(csrfHeader, staleToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        verify(editor).get(1);
        verifyNoMoreInteractions(editor);
    }

    @Test
    void missingKeyAndExpectedVersionRequirePreconditions() throws Exception {
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(STOCK)
                        .with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.field").value("Idempotency-Key"));
        mvc.perform(update("{\"delta\":1,\"expectedOfficeId\":1}").with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isPreconditionRequired()).andExpect(jsonPath("$.field").value("expectedVersion"));
        verifyNoInteractions(editor);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"expectedVersion\":7,\"delta\":1,\"expectedOfficeId\":1}",
            "{\"expectedVersion\":\"9223372036854775808\",\"delta\":1,\"expectedOfficeId\":1}",
            "{\"expectedVersion\":\"1\",\"delta\":2147483648,\"expectedOfficeId\":1}",
            "{\"expectedVersion\":\"1\",\"delta\":1}",
            "{\"expectedVersion\":\"1\",\"expectedOfficeId\":1}",
            "{\"expectedVersion\":\"1\",\"delta\":1,\"metadata\":{\"name\":\" \"}}"})
    void invalidInputReturnsStructuredError(String body) throws Exception {
        mvc.perform(update(body).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PAPER_REQUEST"));
        verifyNoInteractions(editor);
    }

    @Test
    void nonV4KeyIsRejected() throws Exception {
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(STOCK)
                        .header("Idempotency-Key", "7138bc2a-4513-1b89-97ab-ab0001010203")
                        .with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("Idempotency-Key"));
        verifyNoInteractions(editor);
    }

    @Test
    void distinguishesReusedKeyAndVersionConflict() throws Exception {
        byte[] savedConflict = """
                {"status":409,"code":"PAPER_VERSION_CONFLICT","field":"expectedVersion",
                 "paperUrl":"/api/papers-v2/1","currentVersion":"9","receiptFinalized":true}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(editor.update(1, KEY, COMMAND, PATH))
                .thenReturn(new SavedResponse(409, "application/problem+json", savedConflict))
                .thenThrow(new PaperEditorException(PaperEditorException.Code.IDEMPOTENCY_KEY_REUSED,
                        "Ключ уже используется", "Idempotency-Key", null));
        mvc.perform(update(STOCK).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isConflict())
                .andExpect(content().bytes(savedConflict))
                .andExpect(jsonPath("$.code").value("PAPER_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.paperUrl").value(PATH))
                .andExpect(jsonPath("$.currentVersion").value("9"))
                .andExpect(jsonPath("$.receiptFinalized").value(true));
        mvc.perform(update(STOCK).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.currentVersion").doesNotExist())
                .andExpect(jsonPath("$.receiptFinalized").doesNotExist());
    }

    @Test
    void domainFailureUsesTheProtectedRequestFieldNames() throws Exception {
        when(editor.update(1, KEY, COMMAND, PATH)).thenThrow(
                new PaperWriteException(PaperWriteException.Reason.NEGATIVE_STOCK, "Недостаточно листов"));
        mvc.perform(update(STOCK).with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NEGATIVE_STOCK"))
                .andExpect(jsonPath("$.field").value("delta"))
                .andExpect(jsonPath("$.receiptFinalized").doesNotExist());
    }

    @Test
    void activationRequiresExplicitWriterCutoverBeforeAccessingTheSchema() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var boot = new ApplicationContextRunner().withUserConfiguration(PaperEditorActivation.class)
                .withBean(JdbcTemplate.class, () -> jdbc);
        boot.run(context -> assertThat(context).doesNotHaveBean("paperEditorSchemaGate"));
        boot.withPropertyValues("ape.papers.write-mode=protected", "ape.papers.protected-editor.enabled=true").run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("legacy-writers-drained=true"));
        verify(jdbc, never()).execute(anyString());
        boot.withPropertyValues("ape.papers.write-mode=protected", "ape.papers.protected-editor.enabled=true",
                "ape.papers.protected-editor.legacy-writers-drained=true").run(context ->
                assertThat(context).hasBean("paperEditorSchemaGate"));
        verify(jdbc).execute("SELECT version FROM papers WHERE 1 = 0");
    }

    private static MockHttpServletRequestBuilder update(String body) {
        return put(PATH).contentType(MediaType.APPLICATION_JSON).content(body).header("Idempotency-Key", KEY.toString());
    }

    private RequestPostProcessor as(String role) {
        var account = TestAccounts.account(1, "paper-editor", role);
        when(users.findById(1L)).thenReturn(java.util.Optional.of(account));
        return user(new MyUserDetails(account));
    }
}
