package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.AboutCompany;
import com.zyumlik.springboot.alphaprintexpress.controller.Gaming;
import com.zyumlik.springboot.alphaprintexpress.controller.LoginController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@WebMvcTest(controllers = {AboutCompany.class, Gaming.class, LoginController.class, PaperRestController.class}, properties = {
        "spring.config.location=optional:classpath:/route-access-test-no-config/",
        "ape.papers.write-mode=legacy",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
        "APE_REMEMBER_ME_KEY=route-access-test-key"
})
@Import(SecurityConfig.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RouteAccessMvcTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockBean UserRepository userRepository;
    @MockBean LoginService loginService;
    @MockBean PaperService paperService;
    @MockBean PaperLogsService paperLogsService;
    @MockBean PaperWriteService paperWriteService;

    @BeforeEach
    void isolateDependencies() {
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
        assertThat(context.getBeansOfType(EntityManagerFactory.class)).isEmpty();
        reset(userRepository, loginService, paperService, paperLogsService, paperWriteService);
        when(paperLogsService.getAllPaperLogs()).thenReturn(List.of(new PaperLogs()));
        when(paperService.getAllPapers()).thenReturn(List.of());
    }

    @ParameterizedTest(name = "public GET {0}")
    @MethodSource("publicGetPaths")
    void publicGetPagesRemainAvailable(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "public HEAD {0}")
    @MethodSource("publicGetPaths")
    void publicHeadPagesRemainAvailable(String path) throws Exception {
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    static Stream<String> publicGetPaths() {
        return Stream.of("/aboutCompany", "/clicker", "/addUser", "/api/papers", "/api/papers/1");
    }

    @ParameterizedTest(name = "static resource {0}")
    @MethodSource("staticPaths")
    void staticResourcesAndFaviconRemainPublic(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
        mvc.perform(head(path)).andExpect(status().isOk());
    }

    static Stream<String> staticPaths() {
        return Stream.of("/favicon.ico", "/css/css.css", "/js/blocks.js", "/img/logoAPE.svg");
    }

    @Test
    void missingStaticResourcesAre404AndWriteMethodsAreDenied() throws Exception {
        mvc.perform(get("/css/missing-for-route-test.css")).andExpect(status().isNotFound());
        mvc.perform(head("/css/missing-for-route-test.css")).andExpect(status().isNotFound());
        mvc.perform(post("/css/css.css").with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(put("/api/papers/1").with(csrf())).andExpect(status().is3xxRedirection());
    }

    @Test
    void registrationPostKeepsCsrfProtection() throws Exception {
        mvc.perform(post("/saveUser").param("name", "new-user").param("password", "synthetic-password"))
                .andExpect(status().isForbidden());
        when(userRepository.findByName("new-user")).thenReturn(Optional.empty());
        mvc.perform(post("/saveUser").with(csrf())
                        .param("name", "new-user").param("password", "synthetic-password"))
                .andExpect(status().is3xxRedirection());
        verify(loginService).addUser(any(MyUser.class));
    }

    @Test
    void exactRolesAndCombinationsAreEnforced() throws Exception {
        mvc.perform(get("/api/paperLogs").with(authenticated("ROLE_USER", "ROLE_MANAGER")))
                .andExpect(status().isForbidden());
        verify(paperLogsService, never()).getAllPaperLogs();
        mvc.perform(get("/api/paperLogs").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isOk());
        verify(paperLogsService).getAllPaperLogs();
        mvc.perform(head("/api/paperLogs").with(authenticated("ROLE_USER")))
                .andExpect(status().isForbidden());
        mvc.perform(head("/api/paperLogs").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/paperLogs").with(authenticated("ROLE_USER", "ROLE_ADMIN")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/paperLogs/").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/paperLogs/extra").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isForbidden());
    }

    @Test
    void forbiddenWriteAndUnexpectedMethodDoNotCallServices() throws Exception {
        mvc.perform(put("/api/papers").with(authenticated("ROLE_USER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/papers").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        verify(paperService, never()).getPaper(any(Integer.class));
    }

    @Test
    void devicesAndUnknownUrlsFailClosedWithFormEntryPointBehavior() throws Exception {
        mvc.perform(get("/api/devices/1")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/api/devices/1").with(authenticated("ROLE_ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/unknown-route").accept(MediaType.TEXT_HTML))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));
        mvc.perform(get("/unknown-route").with(authenticated("ROLE_USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/unknown-api").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));
        mvc.perform(post("/calculatorPricesResult").with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void malformedJsonIsRejectedAfterAuthorization() throws Exception {
        mvc.perform(put("/api/papers").with(authenticated("ROLE_ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("stackTrace", "java.", "jdbc:", "password"));
        verify(paperService, never()).getPaper(any(Integer.class));
    }

    @Test
    void errorDispatchCannotBypassProtectedRoutes() throws Exception {
        mvc.perform(get("/adminPanel").with(errorDispatch()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/api/paperLogs").with(errorDispatch()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().is3xxRedirection());
        mvc.perform(put("/api/papers").with(errorDispatch()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is3xxRedirection());
        verify(paperLogsService, never()).getAllPaperLogs();
        verify(paperService, never()).getPaper(any(Integer.class));
    }

    @Test
    void bootErrorHandlerRendersErrorsIncludingPostDispatch() throws Exception {
        mvc.perform(get("/error").with(errorDispatch())
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/css/missing.css")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(handler().handlerType(BasicErrorController.class))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.status").value(404));

        var rejected = mvc.perform(post("/saveUser")).andExpect(status().isForbidden()).andReturn();
        mvc.perform(post("/error").with(errorDispatch())
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, rejected.getRequest().getRequestURI())
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, rejected.getResponse().getStatus())
                        .requestAttr(RequestDispatcher.ERROR_MESSAGE, "synthetic internal diagnostic")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(handler().handlerType(BasicErrorController.class))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.trace").doesNotExist());
        mvc.perform(post("/error").with(csrf()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isFound()).andExpect(redirectedUrl("http://localhost/login"));
    }

    @Test
    void loginAndLogoutHeadBehaviorIsObservedWithRealSecurityConfig() throws Exception {
        mvc.perform(head("/login")).andExpect(status().isNotFound());
        mvc.perform(head("/logout")).andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost/login"));
    }

    private RequestPostProcessor authenticated(String... authorities) {
        MyUser account = TestAccounts.account(1, "actor", String.join(",", authorities));
        when(userRepository.findById(1L)).thenReturn(Optional.of(account));
        return user(new MyUserDetails(account));
    }

    private static RequestPostProcessor errorDispatch() {
        return request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            return request;
        };
    }
}
