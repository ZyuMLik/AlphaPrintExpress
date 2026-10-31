package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.AboutCompany;
import com.zyumlik.springboot.alphaprintexpress.controller.LoginController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.beans.factory.annotation.Autowired;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AboutCompany.class, LoginController.class, PaperRestController.class})
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "APE_REMEMBER_ME_KEY=test-only-remember-me-key",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
})
class SecurityMvcTests {

    @Autowired
    MockMvc mockMvc;

    // SecurityConfig creates MyUserDetailService, whose repository is never called in these tests.
    @MockBean
    UserRepository userRepository;

    @MockBean
    LoginService loginService;

    @MockBean
    PaperService paperService;

    @MockBean
    PaperLogsService paperLogsService;

    @MockBean
    OfficeService officeService;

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
                .andExpect(status().isForbidden());
    }

    @Test
    void logoutWithoutCsrfIsRejected() throws Exception {
        mockMvc.perform(post("/logout"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "test-user", authorities = "ROLE_USER")
    void authenticatedLogoutWithCsrfRedirectsToRoot() throws Exception {
        mockMvc.perform(post("/logout").with(csrf()))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    @WithMockUser(username = "ordinary-user", authorities = "ROLE_USER")
    void ordinaryUserCannotModifyPapers() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/papers")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }
}
