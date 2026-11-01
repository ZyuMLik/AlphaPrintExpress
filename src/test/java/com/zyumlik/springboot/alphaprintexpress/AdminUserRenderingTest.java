package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.LoginController;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import javax.sql.DataSource;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.security.web.SecurityFilterChain;
import static org.mockito.Mockito.mockingDetails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LoginController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.config.location=optional:classpath:/xss-test-no-config/",
        "APE_REMEMBER_ME_KEY=test-only-xss-key",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
})
@WithMockUser(authorities = "ROLE_SUPER_ADMIN")
class AdminUserRenderingTest {
    @Autowired MockMvc mvc;
    @MockBean UserRepository repository;
    @MockBean LoginService loginService;
    @Autowired ConfigurableEnvironment environment;
    @Autowired ConfigurableApplicationContext context;

    @Test
    void configurationIsIsolatedFromProduction() {
        for (var source : environment.getPropertySources()) {
            System.out.println("Test PropertySource: " + source.getName());
            assertThat(source.getName().startsWith("Config resource "))
                    .as("No external config resource must be loaded").isFalse();
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String key : enumerable.getPropertyNames()) {
                    String normalized = key.toLowerCase(java.util.Locale.ROOT).replace('_', '.');
                    boolean databaseSetting = normalized.startsWith("spring.datasource.")
                            || normalized.startsWith("spring.jpa.")
                            || normalized.startsWith("spring.r2dbc.")
                            || normalized.startsWith("ape.")
                            || normalized.contains("mysql")
                            || normalized.contains("password")
                            || normalized.contains("secret");
                    boolean syntheticKey = key.equals("APE_REMEMBER_ME_KEY")
                            && source.getName().equals("Inlined Test Properties");
                    assertThat(databaseSetting && !syntheticKey)
                            .as("No database or production credential settings in property sources")
                            .isFalse();
                }
            }
        }
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(EntityManagerFactory.class)).isEmpty();
        assertThat(mockingDetails(repository).isMock()).isTrue();
        assertThat(mockingDetails(loginService).isMock()).isTrue();
        assertThat(context.getBeansOfType(SecurityConfig.class)).hasSize(1);
        assertThat(context.getBeanNamesForType(SecurityFilterChain.class))
                .containsExactly("securityFilterChain");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Обычный логин", "<b>login</b>",
            "<img src=x onerror=alert(1)>", "<span onclick=alert(1)>login</span>",
            "\"><script>alert(1)</script>"})
    void loginIsTextInRenderedEditingAndListPages(String name) throws Exception {
        MyUser user = new MyUser();
        user.setId(42);
        user.setName(name);
        user.setPassword("test-only-placeholder");
        user.setRoles("ROLE_USER");
        when(repository.findById(42L)).thenReturn(java.util.Optional.of(user));
        when(repository.findAll()).thenReturn(List.of(user));

        String editing = mvc.perform(get("/userEditing").param("userID", "42"))
                .andExpect(status().isOk()).andExpect(view().name("adminPanel/user-editing"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String listing = mvc.perform(get("/adminPanel"))
                .andExpect(status().isOk()).andExpect(view().name("adminPanel/admin-panel"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        // Assert the actual rendered HTML, with independently escaped expectations.
        String escaped = name.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
        assertThat(editing).contains("Удалить " + escaped + " из базы?")
                .contains("name=\"name\" value=\"" + escaped + "\"")
                .contains("data-bs-target=\"#deleteUser\"", "id=\"deleteUser\"",
                        "action=\"deleteUser\"", "method=\"post\"", "name=\"userID\" value=\"42\"",
                        "data-bs-dismiss=\"modal\"", "action=\"saveEditUser\"", "name=\"_csrf\"");
        assertThat(listing).contains("<td>" + escaped + "</td>")
                .contains("action=\"userEditing\"", "name=\"userID\" value=\"42\"");
        for (String html : List.of(editing, listing)) {
            assertThat(html).doesNotContain("<b>login</b>", "<img src=x", "<span onclick=",
                    "<script>alert(1)</script>");
        }
    }
}
