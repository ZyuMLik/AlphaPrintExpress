package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.*;
import com.zyumlik.springboot.alphaprintexpress.controller.*;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.model.*;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.*;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.*;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest({LoginController.class, PaperController.class, PricesController.class, PaperRestController.class})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({SecurityConfig.class, LoginService.class})
@TestPropertySource(properties = {"spring.config.location=optional:classpath:/isolated-tests/", "APE_REMEMBER_ME_KEY=test-only",
        "ape.papers.write-mode=legacy",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"})
class AccountStateMvcTest {
    @Autowired MockMvc mvc;
    @MockBean UserRepository repository;
    @MockBean jakarta.persistence.EntityManager em;
    @MockBean PaperService papers;
    @MockBean PaperLogsService logs;
    @MockBean OfficeService offices;
    @MockBean PaperWriteService paperWriteService;
    @MockBean PricesService<PriceOfPrinting> printing;
    @MockBean PricesService<PaperPrices> paperPrices;
    @MockBean PricesService<PricesForEnvelopes> envelopes;
    @MockBean PricesService<PriceOfLamination> lamination;
    @MockBean PricesService<PriceOfLaminationAgency> agency;
    @MockBean PricesService<PostPrintingProcessing> processing;

    MyUser actor;
    MockHttpSession session;
    @BeforeEach void setup() {
        actor = TestAccounts.account(1, "actor", "ROLE_SUPER_ADMIN,ROLE_ADMIN");
        when(repository.findById(1L)).thenReturn(Optional.of(actor));
        when(repository.findForUpdate(1)).thenReturn(Optional.of(actor));
        session = new MockHttpSession();
        var principal = new MyUserDetails(actor);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
    }
    @Test void selfDeleteAndRoleRemovalDeniedDespiteForgedActorId() throws Exception {
        mvc.perform(post("/deleteUser").session(session).with(csrf()).param("userID", "1").param("actorId", "2"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/saveEditUser").session(session).with(csrf()).param("userID", "1")
                .param("name", "changed").param("roles", "ROLE_ADMIN").param("initiatorId", "2"))
                .andExpect(status().isForbidden());
        assertThat(actor.getName()).isEqualTo("actor");
        verify(repository, never()).delete(any()); verify(repository, never()).saveAndFlush(any());
    }
    @Test void renameThenSelfDeleteStillDeniedAndUiExplainsRule() throws Exception {
        mvc.perform(post("/saveEditUser").session(session).with(csrf()).param("userID", "1")
                .param("name", "renamed").param("roles", "ROLE_SUPER_ADMIN"))
                .andExpect(redirectedUrl("/adminPanel"));
        mvc.perform(get("/userEditing").session(session).param("userID", "1"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Это ваша учётная запись")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("action=\"deleteUser\""))));
        mvc.perform(post("/deleteUser").session(session).with(csrf()).param("userID", "1")).andExpect(status().isForbidden());
    }
    @ParameterizedTest
    @ValueSource(strings = {"/adminPanel", "/userEditing?userID=1", "/addNewPaper", "/priceOfPrintingEditing?priceID=1"})
    void revocationAffectsExistingSessionAcrossControllers(String path) throws Exception {
        actor.setRoles("ROLE_USER");
        mvc.perform(get(path).session(session)).andExpect(status().isForbidden());
        verifyNoInteractions(papers, printing);
    }
    @Test void revocationProtectsRestWrite() throws Exception {
        actor.setRoles("ROLE_USER");
        mvc.perform(put("/api/papers").session(session).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()); verifyNoInteractions(papers);
    }
    @Test void restoredRememberMeSessionIsRecheckedOnEveryRequest() throws Exception {
        when(repository.findByName("actor")).thenReturn(Optional.of(actor));
        var result = mvc.perform(get("/adminPanel").cookie(rememberCookie())).andExpect(status().isOk()).andReturn();
        var remembered = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(remembered).isNotNull();
        var context = (org.springframework.security.core.context.SecurityContext) remembered.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(context.getAuthentication()).isInstanceOf(RememberMeAuthenticationToken.class);
        actor.setRoles("ROLE_USER");
        mvc.perform(get("/adminPanel").session(remembered)).andExpect(status().is3xxRedirection());
        verify(repository, times(2)).findById(1L);
    }

    @Test void rememberMeRestorationDoesNotAcceptAnOldTabCsrfToken() throws Exception {
        when(repository.findByName("actor")).thenReturn(Optional.of(actor));
        var page = mvc.perform(get("/login").cookie(rememberCookie())).andExpect(status().isOk()).andReturn();
        MockHttpSession expired = (MockHttpSession) page.getRequest().getSession(false);
        var token = (org.springframework.security.web.csrf.CsrfToken)
                page.getRequest().getAttribute(org.springframework.security.web.csrf.CsrfToken.class.getName());
        assertThat(expired).isNotNull();
        assertThat(token).isNotNull();
        expired.invalidate();

        mvc.perform(put("/api/papers").cookie(rememberCookie()).session(expired)
                        .header(token.getHeaderName(), token.getToken())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(paperWriteService);

        var reopened = mvc.perform(get("/adminPanel").cookie(rememberCookie())).andExpect(status().isOk()).andReturn();
        var restored = (MockHttpSession) reopened.getRequest().getSession(false);
        var freshToken = (org.springframework.security.web.csrf.CsrfToken)
                reopened.getRequest().getAttribute(org.springframework.security.web.csrf.CsrfToken.class.getName());
        assertThat(restored).isNotNull().isNotSameAs(expired);
        assertThat(freshToken).isNotNull();
        var security = (org.springframework.security.core.context.SecurityContext) restored.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(security.getAuthentication()).isInstanceOf(RememberMeAuthenticationToken.class);
        mvc.perform(put("/api/papers").session(restored)
                        .header(token.getHeaderName(), token.getToken())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(paperWriteService);
        mvc.perform(put("/api/papers").session(restored)
                        .header(freshToken.getHeaderName(), freshToken.getToken())
                        .contentType("application/json").content("""
                                {"id":1,"name":"Synthetic","cell":"T-01","density":300,
                                 "width":324,"height":487,"officePaper":{"id":1},"sheets":20}
                                """))
                .andExpect(status().isOk());
        verify(paperWriteService).update(eq(1), any(), eq(20));
    }
    @Test void deletedAccountInvalidatesSession() throws Exception {
        when(repository.findById(1L)).thenReturn(Optional.empty());
        mvc.perform(get("/adminPanel").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
    }
    @Test void databaseFailureIs503AndSessionCanRetry() throws Exception {
        when(repository.findById(1L)).thenThrow(new DataAccessResourceFailureException("synthetic"));
        mvc.perform(get("/adminPanel").session(session)).andExpect(status().isServiceUnavailable());
        assertThat(session.isInvalid()).isFalse();
        doReturn(Optional.of(actor)).when(repository).findById(1L);
        mvc.perform(get("/adminPanel").session(session)).andExpect(status().isOk());
    }
    @ParameterizedTest
    @ValueSource(strings = {"/css/blocks.css", "/js/blocks.js", "/img/logoAPE.svg", "/favicon/site.webmanifest"})
    void staticResourcesSkipDatabase(String path) throws Exception {
        mvc.perform(get(path).session(session)).andExpect(status().isOk());
        verify(repository, never()).findById(anyLong());
    }
    @Test void superAdminDoesNotImplicitlyGainAdmin() throws Exception {
        actor.setRoles("ROLE_SUPER_ADMIN");
        mvc.perform(get("/addNewPaper").session(session)).andExpect(status().isForbidden());
        actor.setRoles("ROLE_ADMIN");
        mvc.perform(get("/addNewPaper").session(session)).andExpect(status().isOk());
    }
    @Test void rememberMeRestorationUsesCurrentRoles() throws Exception {
        when(repository.findByName("actor")).thenReturn(Optional.of(actor));
        actor.setRoles("ROLE_USER");
        // Spring requests full login for an insufficient remember-me authentication.
        mvc.perform(get("/adminPanel").cookie(rememberCookie())).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));
        verify(repository).findById(1L);
    }
    @Test void databaseFailureDuringRememberMeRestorationIsControlled() throws Exception {
        when(repository.findByName("actor")).thenThrow(new DataAccessResourceFailureException("synthetic"));
        mvc.perform(get("/adminPanel").cookie(rememberCookie())).andExpect(status().isServiceUnavailable());
        verify(repository, never()).findAll();
    }
    @Test void reusedNumericIdCannotInheritSessionOrRememberMe() throws Exception {
        var cookie = rememberCookie();
        var replacement = TestAccounts.account(1, "actor", "ROLE_SUPER_ADMIN,ROLE_ADMIN");
        when(repository.findById(1L)).thenReturn(Optional.of(replacement));
        when(repository.findByName("actor")).thenReturn(Optional.of(replacement));
        mvc.perform(get("/adminPanel").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/adminPanel").cookie(cookie)).andExpect(status().is3xxRedirection());
    }

    @Test void loginIssuesInstanceBoundCookieAndPasswordChangeInvalidatesIt() throws Exception {
        actor.setPassword(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("synthetic-login-pass"));
        when(repository.findByName("actor")).thenReturn(Optional.of(actor));
        var loggedIn = mvc.perform(post("/login").with(csrf())
                        .param("username", "actor").param("password", "synthetic-login-pass").param("remember-me", "on"))
                .andExpect(status().is3xxRedirection()).andReturn();
        var cookie = loggedIn.getResponse().getCookie("remember-me");
        assertThat(cookie).isNotNull();
        assertThat(new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.UTF_8))
                .contains(":APE-INSTANCE-1:");
        mvc.perform(get("/adminPanel").cookie(cookie)).andExpect(status().isOk());
        actor.setPassword(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("synthetic-changed-pass"));
        mvc.perform(get("/adminPanel").cookie(cookie)).andExpect(status().is3xxRedirection());
    }

    @Test void oldRememberMeFormatIsRejected() throws Exception {
        when(repository.findByName("actor")).thenReturn(Optional.of(actor));
        long expiry = System.currentTimeMillis() + 60000;
        String old = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("actor:" + expiry + ":synthetic-hash:test-only").getBytes(StandardCharsets.UTF_8)));
        var cookie = new Cookie("remember-me", Base64.getEncoder().encodeToString(
                ("actor:" + expiry + ":SHA256:" + old).getBytes(StandardCharsets.UTF_8)));
        mvc.perform(get("/adminPanel").cookie(cookie)).andExpect(status().is3xxRedirection());
    }

    Cookie rememberCookie() throws Exception {
        long expiry = System.currentTimeMillis() + 60000;
        String signature = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("APE-INSTANCE-1:" + actor.getAccountInstanceUuid() + ":actor:" + expiry + ":synthetic-hash:test-only").getBytes(StandardCharsets.UTF_8)));
        String token = "actor:" + expiry + ":APE-INSTANCE-1:" + signature;
        return new Cookie("remember-me", Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8)));
    }
}
