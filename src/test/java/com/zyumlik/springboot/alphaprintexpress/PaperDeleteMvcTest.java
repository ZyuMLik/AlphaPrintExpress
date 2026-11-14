package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperDeleteController;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperEditorSnapshot;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository.SavedResponse;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PaperDeleteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorException;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = PaperDeleteController.class, properties = {
        "spring.config.location=optional:classpath:/paper-delete-mvc-no-config/",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=test-only-paper-delete-mvc-key",
        "ape.papers.write-mode=protected",
        "ape.papers.protected-editor.enabled=true",
        "ape.papers.protected-editor.legacy-writers-drained=true"
})
@Import(SecurityConfig.class)
class PaperDeleteMvcTest {
    private static final String PATH = "/api/papers-v2/21";
    private static final UUID KEY = UUID.fromString("7138bc2a-4513-4b89-97ab-ab0001010203");
    private static final String BODY = "{\"expectedVersion\":\"7\",\"expectedOfficeId\":2}";

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository users;
    @MockBean PaperDeleteService deletes;

    @BeforeEach
    void verifyIsolation() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
    }

    private RequestPostProcessor as(String role) {
        var account = TestAccounts.account(8, "paper-delete", role);
        when(users.findById(8L)).thenReturn(java.util.Optional.of(account));
        return user(new MyUserDetails(account));
    }

    @Test
    void superAdminWithoutAdminRoleCanPreviewAndDelete() throws Exception {
        when(deletes.get(21)).thenReturn(new PaperEditorSnapshot(
                new PaperWriteResult(21, "B-01", "Бумага", 300, 660, 960, 20, Instant.EPOCH,
                        new PaperWriteResult.OfficeView(2, "Маркса")), "7"));
        when(deletes.delete(21, KEY, 7, 2)).thenReturn(new SavedResponse(204, "application/json", new byte[0]));

        mvc.perform(get(PATH + "/delete-preview").with(as("ROLE_SUPER_ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value("7"));
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("Idempotency-Key", KEY.toString())
                        .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isNoContent());
        verify(deletes).delete(21, KEY, 7, 2);
    }

    @Test
    void adminWithoutSuperAdminCannotDeleteAndCsrfIsRequired() throws Exception {
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("Idempotency-Key", KEY.toString()).with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("Idempotency-Key", KEY.toString())
                        .with(as("ROLE_SUPER_ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(deletes);
    }

    @Test
    void staleVersionAndReusedKeyAreStructuredConflicts() throws Exception {
        when(deletes.delete(21, KEY, 7, 2)).thenThrow(
                new PaperEditorException(PaperEditorException.Code.PAPER_VERSION_CONFLICT,
                        "Позиция изменена", "expectedVersion", 8L),
                new PaperEditorException(PaperEditorException.Code.IDEMPOTENCY_KEY_REUSED,
                        "Ключ уже используется", "Idempotency-Key", null));
        var request = delete(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                .header("Idempotency-Key", KEY.toString()).with(as("ROLE_SUPER_ADMIN"))
                .with(csrf());
        mvc.perform(request).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAPER_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.currentVersion").value("8"));
        mvc.perform(request).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void keyAndVersionAreRequiredAndV4IsEnforced() throws Exception {
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("Idempotency-Key", "7138bc2a-4513-1b89-97ab-ab0001010203")
                        .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":7,\"expectedOfficeId\":2}")
                        .header("Idempotency-Key", KEY.toString())
                        .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(deletes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"9223372036854775808", "99999999999999999999",
            "-9223372036854775808", "-9223372036854775809", "-1", "abc"})
    void rejectsVersionsOutsideNonNegativeLongRange(String value) throws Exception {
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":\"" + value + "\",\"expectedOfficeId\":2}")
                        .header("Idempotency-Key", KEY.toString())
                        .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PAPER_REQUEST"))
                .andExpect(jsonPath("$.field").value("expectedVersion"));
        verifyNoInteractions(deletes);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, Long.MAX_VALUE})
    void acceptsNonNegativeLongBounds(long value) throws Exception {
        when(deletes.delete(21, KEY, value, 2)).thenReturn(new SavedResponse(204, "application/json", new byte[0]));
        mvc.perform(delete(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":\"" + value + "\",\"expectedOfficeId\":2}")
                        .header("Idempotency-Key", KEY.toString())
                        .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isNoContent());
        verify(deletes).delete(21, KEY, value, 2);
    }
}
