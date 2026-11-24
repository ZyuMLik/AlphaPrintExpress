package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.AboutCompany;
import com.zyumlik.springboot.alphaprintexpress.controller.LoginController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.SessionContextController;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;

@WebMvcTest(controllers = {AboutCompany.class, LoginController.class, PaperRestController.class, SessionContextController.class})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@TestPropertySource(properties = {
        "APE_REMEMBER_ME_KEY=test-only-remember-me-key",
        "ape.papers.write-mode=legacy",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
})
class SecurityMvcTests {

    @Autowired
    MockMvc mockMvc;

    @MockBean
    UserRepository userRepository;

    @MockBean
    LoginService loginService;

    @MockBean
    PaperService paperService;

    @MockBean
    PaperLogsService paperLogsService;

    @MockBean
    PaperWriteService paperWriteService;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void publicGetPageIsAvailableWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/aboutCompany"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/addUser"))
                .andExpect(status().isOk());
    }

    @Test
    void postWithoutCsrfIsRejected() throws Exception {
        mockMvc.perform(post("/saveUser")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("name", "test-user"))
                .andExpect(status().isForbidden());
    }

    @Test
    void postWithInvalidCsrfIsRejected() throws Exception {
        mockMvc.perform(post("/saveUser")
                        .with(csrf().useInvalidToken())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("name", "test-user"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("X-APE-Request-Error", "csrf"));
    }

    @Test
    void logoutWithoutCsrfIsRejected() throws Exception {
        mockMvc.perform(post("/logout"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithAccount(username = "test-user", authorities = "ROLE_USER")
    void authenticatedLogoutWithCsrfRedirectsToRoot() throws Exception {
        mockMvc.perform(post("/logout").with(csrf()))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void realLoginFlowRequiresCsrfAndSuccessfulPostCreatesSession() throws Exception {
        var account = TestAccounts.account(1, "login-user", "ROLE_ADMIN");
        account.setPassword(passwordEncoder.encode("synthetic-password"));
        when(userRepository.findByName("login-user")).thenReturn(java.util.Optional.of(account));
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(account));
        when(paperLogsService.getAllPaperLogs()).thenReturn(java.util.List.of());

        mockMvc.perform(post("/login").param("username", "login-user")
                        .param("password", "synthetic-password"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/login").with(csrf().useInvalidToken())
                        .param("username", "login-user").param("password", "synthetic-password"))
                .andExpect(status().isForbidden());
        MvcResult login = mockMvc.perform(post("/login").with(csrf())
                        .param("username", "login-user").param("password", "synthetic-password"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/"))
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        mockMvc.perform(get("/api/paperLogs").session(session))
                .andExpect(status().isOk());
    }

    @Test
    void getAndHeadLogoutDoNotInvalidateAuthenticatedSession() throws Exception {
        MockHttpSession session = authenticatedAdminSession();
        mockMvc.perform(get("/logout").session(session))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()
                        .contains("method=\"post\" action=\"/logout\"")).isTrue());
        assertThat(session.isInvalid()).isFalse();
        mockMvc.perform(get("/api/paperLogs").session(session)).andExpect(status().isOk());

        mockMvc.perform(head("/logout").session(session))
                .andExpect(status().isForbidden());
        assertThat(session.isInvalid()).isFalse();
        mockMvc.perform(get("/api/paperLogs").session(session)).andExpect(status().isOk());
    }

    @Test
    void onlyValidLogoutPostInvalidatesAuthenticatedSession() throws Exception {
        MockHttpSession missingCsrfSession = authenticatedAdminSession();
        mockMvc.perform(post("/logout").session(missingCsrfSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/paperLogs").session(missingCsrfSession))
                .andExpect(status().isOk());

        MockHttpSession invalidCsrfSession = authenticatedAdminSession();
        mockMvc.perform(post("/logout").session(invalidCsrfSession).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/paperLogs").session(invalidCsrfSession))
                .andExpect(status().isOk());

        MockHttpSession validCsrfSession = authenticatedAdminSession();
        mockMvc.perform(post("/logout").session(validCsrfSession).with(csrf()))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/"));
        assertThat(validCsrfSession.isInvalid()).isTrue();
        mockMvc.perform(get("/api/paperLogs").session(validCsrfSession))
                .andExpect(status().isFound()).andExpect(redirectedUrl("http://localhost/login"));
    }

    private MockHttpSession authenticatedAdminSession() throws Exception {
        var account = TestAccounts.account(1, "session-admin", "ROLE_ADMIN");
        account.setPassword(passwordEncoder.encode("synthetic-password"));
        when(userRepository.findByName("session-admin")).thenReturn(java.util.Optional.of(account));
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(account));
        when(paperLogsService.getAllPaperLogs()).thenReturn(java.util.List.of());
        MvcResult login = mockMvc.perform(post("/login").with(csrf())
                        .param("username", "session-admin").param("password", "synthetic-password"))
                .andExpect(status().is3xxRedirection()).andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    @Test
    @WithAccount(username = "ordinary-user", authorities = "ROLE_USER")
    void ordinaryUserCannotModifyPapers() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/papers")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("X-APE-Request-Error"));
    }

    @Test
    void contextExposesOnlyCurrentAccountWithNoStore() throws Exception {
        mockMvc.perform(get(SessionContextController.PATH))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.accountId").doesNotExist())
                .andExpect(jsonPath("$.paperAdmin").value(false))
                .andExpect(jsonPath("$.csrfToken").isNotEmpty());
        mockMvc.perform(get(SessionContextController.PATH).session(authenticatedAdminSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value("1"))
                .andExpect(jsonPath("$.paperAdmin").value(true))
                .andExpect(jsonPath("$.paperDelete").value(false));
    }

    @Test
    void currentAccountCannotSubmitOriginalAccountsCommandEvenWithValidCsrf() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/papers")
                        .session(authenticatedAdminSession()).with(csrf())
                        .header("X-APE-Expected-Account", "2")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("X-APE-Request-Error", "account-changed"));
    }
}
