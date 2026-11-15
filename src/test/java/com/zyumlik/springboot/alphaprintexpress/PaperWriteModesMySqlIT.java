package com.zyumlik.springboot.alphaprintexpress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.config.*;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperController;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperWriteErrorHandler;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperDeleteController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.*;
import com.zyumlik.springboot.alphaprintexpress.service.*;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockServletContext;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real production controllers/security/services; a fresh owned MySQL, no application configuration or HTTP port. */
class PaperWriteModesMySqlIT {
    private static final PaperFields FIELDS = new PaperFields("A-01", "Бумага", 300, 324, 487, 1);
    private static PaperWriteMySqlFixture mysql;
    private static HikariDataSource assertions;
    private static JdbcTemplate jdbc;
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = PaperRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = {PaperRepository.class, OfficeRepository.class, PaperLogsRepository.class}))
    @Import({SecurityConfig.class, PaperEditorActivation.class, PaperController.class, PaperRestController.class,
            PaperEditorController.class, PaperDeleteController.class, PaperWriteErrorHandler.class,
            PaperWriteService.class, PaperDeleteService.class,
            PaperEditorService.class, PaperOperationRepository.class, PaperLogsServiceImpl.class,
            PaperServiceImpl.class, OfficeServiceImpl.class})
    static class Config {
        @Bean org.springframework.boot.autoconfigure.web.servlet.DispatcherServletPath dispatcherServletPath() {
            return () -> "/";
        }
        @Bean(destroyMethod = "close") HikariDataSource dataSource() { return mysql.dataSource(); }
        @Bean JdbcTemplate jdbcTemplate(DataSource dataSource) { return new JdbcTemplate(dataSource); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setManagedTypes(PersistenceManagedTypes.of(
                    Paper.class.getName(), Office.class.getName(), PaperLogs.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
            return factory;
        }
        @Bean JpaTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }
        @Bean WebMvcConfigurer openEntityManagerInView(EntityManagerFactory factory) {
            return new WebMvcConfigurer() {
                @Override public void addInterceptors(InterceptorRegistry registry) {
                    var interceptor = new OpenEntityManagerInViewInterceptor();
                    interceptor.setEntityManagerFactory(factory);
                    registry.addWebRequestInterceptor(interceptor);
                }
            };
        }
        // These tests check controller routing and writes; existing rendering suites verify the actual templates.
        @Bean InternalResourceViewResolver views() { return new InternalResourceViewResolver("/views/", ".html"); }
    }

    @BeforeAll
    static void startDatabase() throws Exception {
        mysql = new PaperWriteMySqlFixture(Boolean.getBoolean("ape.paper.mysql.home-lab"));
        assertions = mysql.dataSource();
        jdbc = new JdbcTemplate(assertions);
        new ResourceDatabasePopulator(new ClassPathResource("mysql-it/papers-legacy.sql"),
                new FileSystemResource("db/migrations/papers/V1__add_paper_version.sql"),
                new FileSystemResource("db/migrations/papers/V2__create_paper_write_requests.sql"),
                new FileSystemResource("db/migrations/papers/V3__widen_paper_log_text.sql")).execute(assertions);
        String expected = System.getProperty("ape.paper.mysql.expected-version");
        if (expected != null) {
            assertThat(jdbc.queryForObject("select version()", String.class).split("-", 2)[0]).isEqualTo(expected);
        }
    }

    @BeforeEach
    void seed() {
        jdbc.update("delete from paper_write_requests");
        jdbc.update("delete from paper_logs");
        jdbc.update("delete from papers");
        jdbc.update("delete from offices");
        jdbc.update("insert into offices (id, office) values (1, 'Крылова'), (2, 'Маркса')");
        jdbc.update("""
                insert into papers (id, cell, name, density, width, height, sheets, office_id, date_of_changes)
                values (1, 'A-01', 'Бумага', 300, 324, 487, 20, 1, '2026-01-01')
                """);
    }

    private void start(String mode) {
        start(mode, "legacy");
    }

    private void start(String mode, String view) {
        stopContext();
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        context.getEnvironment().getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated-paper-write-modes", Map.of(
                "ape.papers.write-mode", mode, "ape.papers.view-mode", view,
                "APE_REMEMBER_ME_KEY", "test-only-write-modes-key",
                "ape.papers.protected-editor.enabled", mode.equals("protected"),
                "ape.papers.protected-editor.legacy-writers-drained", mode.equals("protected"))));
        context.register(Config.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void stopContext() {
        SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
            context = null;
        }
    }

    @AfterAll
    static void stopDatabase() throws Exception {
        if (assertions != null) assertions.close();
        if (mysql != null) {
            mysql.close();
            assertThat(mysql.isClosed()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "paused", "protected"})
    void directLegacyHttpRequestsObeyModeEvenWithAdminAndCsrf(String mode) throws Exception {
        start(mode);
        for (boolean json : List.of(true, false)) {
            var request = json ? legacyPut() : saveForm("1");
            String before = snapshot();
            var response = mvc.perform(request.with(as("ROLE_ADMIN")).with(csrf()));
            if (mode.equals("legacy")) {
                response.andExpect(status().is(json ? 200 : 302));
            } else {
                response.andExpect(status().is(mode.equals("paused") ? 503 : 409))
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.code").value(mode.equals("paused")
                                ? "PAPER_WRITES_PAUSED" : "PAPER_LEGACY_WRITE_DISABLED"));
                assertThat(snapshot()).isEqualTo(before);
            }
        }
        if (mode.equals("legacy")) {
            assertThat(stock()).isEqualTo(22);
            assertThat(count("paper_logs")).isEqualTo(2);
            assertThat(count("paper_write_requests")).isZero();
            assertThat(jdbc.queryForObject("select version from papers where id=1", Long.class)).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "paused", "protected"})
    void creationDoesNotReplaceExistingPaperAndDeletionRetainsItsRole(String mode) throws Exception {
        start(mode);
        String beforeInvalidId = snapshot();
        mvc.perform(saveForm("-1").with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("paper", "id"));
        assertThat(snapshot()).isEqualTo(beforeInvalidId);
        for (String id : new String[]{null, "0"}) {
            String before = snapshot();
            var response = mvc.perform(saveForm(id).with(as("ROLE_ADMIN")).with(csrf()));
            if (mode.equals("paused")) {
                response.andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PAPER_WRITES_PAUSED"));
                assertThat(snapshot()).isEqualTo(before);
            } else {
                response.andExpect(status().isFound()).andExpect(redirectedUrl("/papersKrilova"));
                assertThat(stock()).isEqualTo(20);
                assertThat(jdbc.queryForObject("select version from papers where id=1", Long.class)).isZero();
            }
        }
        String before = snapshot();
        mvc.perform(post("/deletePaper").param("paperID", "1").with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(before);
        var deletion = mvc.perform(post("/deletePaper").param("paperID", "1").with(as("ROLE_SUPER_ADMIN")).with(csrf()));
        if (mode.equals("paused")) {
            deletion.andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PAPER_WRITES_PAUSED"));
            assertThat(snapshot()).isEqualTo(before);
        } else if (mode.equals("protected")) {
            deletion.andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAPER_LEGACY_WRITE_DISABLED"));
            assertThat(snapshot()).isEqualTo(before);
            mvc.perform(protectedDelete(UUID.randomUUID(), 0, 1)
                    .with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                    .andExpect(status().isNoContent());
            assertThat(count("papers")).isEqualTo(2);
            assertThat(count("paper_logs")).isEqualTo(3);
            assertThat(count("paper_write_requests")).isEqualTo(1);
        } else {
            deletion.andExpect(status().isFound());
            assertThat(count("papers")).isEqualTo(2);
            assertThat(count("paper_logs")).isEqualTo(3);
            assertThat(jdbc.queryForList("select paper_old from paper_logs order by id", String.class))
                    .startsWith("Добавление", "Добавление");
            assertThat(jdbc.queryForObject("select paper_update from paper_logs order by id desc limit 1", String.class))
                    .isEqualTo("Удаление");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "paused", "protected"})
    void protectedEndpointAndPublicReadsFollowTheSelectedMode(String mode) throws Exception {
        start(mode);
        String before = snapshot();
        for (String path : List.of("/", "/papers", "/papersKrilova", "/papersMarksa", "/api/papers", "/api/papers/1")) {
            mvc.perform(get(path)).andExpect(status().isOk());
            mvc.perform(head(path)).andExpect(status().isOk());
        }
        mvc.perform(get("/searchPapers").param("name", "Бумага").param("sort", "0")).andExpect(status().isOk());
        UUID key = UUID.randomUUID();
        var response = mvc.perform(editorPut(key, 0).with(as("ROLE_ADMIN")).with(csrf()));
        if (mode.equals("protected")) {
            byte[] body = response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            assertThat(stock()).isEqualTo(16);
            assertThat(count("paper_logs")).isEqualTo(1);
            assertThat(count("paper_write_requests")).isEqualTo(1);
            String committed = snapshot();
            mvc.perform(editorPut(key, 0).with(as("ROLE_ADMIN")).with(csrf()))
                    .andExpect(status().isOk()).andExpect(content().bytes(body));
            assertThat(snapshot()).isEqualTo(committed);
        } else {
            response.andExpect(status().isForbidden());
            mvc.perform(get("/api/papers-v2/1").with(as("ROLE_ADMIN"))).andExpect(status().isForbidden());
            assertThat(snapshot()).isEqualTo(before);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "paused", "protected"})
    void modesCannotBypassRolesOrCsrf(String mode) throws Exception {
        start(mode);
        String before = snapshot();
        for (String role : List.of("ROLE_USER", "ROLE_SUPER_ADMIN")) {
            for (var request : List.of(legacyPut(), saveForm("1"), saveForm("0"), editorPut(UUID.randomUUID(), 0))) {
                mvc.perform(request.with(as(role)).with(csrf())).andExpect(status().isForbidden());
            }
        }
        for (boolean invalid : List.of(false, true)) {
            for (var request : List.of(legacyPut(), saveForm("1"), saveForm("0"), editorPut(UUID.randomUUID(), 0))) {
                request.with(as("ROLE_ADMIN"));
                if (invalid) request.with(csrf().useInvalidToken());
                mvc.perform(request).andExpect(status().isForbidden());
            }
            var deletion = post("/deletePaper").param("paperID", "1").with(as("ROLE_SUPER_ADMIN"));
            if (invalid) deletion.with(csrf().useInvalidToken());
            mvc.perform(deletion).andExpect(status().isForbidden());
        }
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "paused", "protected"})
    void internalServiceCallsCannotBypassTheMode(String mode) throws Exception {
        start(mode);
        var principal = new MyUserDetails(TestAccounts.account(1, "mode-test", "ROLE_ADMIN"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        var writer = context.getBean(PaperWriteService.class);
        String before = snapshot();
        if (!mode.equals("legacy")) {
            assertThatThrownBy(() -> writer.update(1, FIELDS, 1)).isInstanceOf(PaperWriteModeException.class);
        }
        if (!mode.equals("protected")) {
            assertThatThrownBy(() -> context.getBean(PaperEditorService.class).update(1, UUID.randomUUID(),
                    new PaperEditorService.Command(0, 1, 1, null), "/api/papers-v2/1"))
                    .isInstanceOf(PaperWriteModeException.class);
            var tx = new TransactionTemplate(context.getBean(JpaTransactionManager.class));
            assertThatThrownBy(() -> tx.execute(status -> writer.updateFromEditor(1, 0, 1, 1, null)))
                    .isInstanceOf(PaperWriteModeException.class);
        }
        if (mode.equals("paused")) {
            assertThatThrownBy(() -> writer.create(FIELDS, 20, 0)).isInstanceOf(PaperWriteModeException.class);
        }
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void cutoverAndCompatibleRollbackRetainVersionsJournalAndReceipts() throws Exception {
        start("legacy");
        mvc.perform(legacyPut().with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk());
        String committedLegacy = snapshot();
        start("paused");
        mvc.perform(legacyPut().with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isServiceUnavailable());
        mvc.perform(editorPut(UUID.randomUUID(), 1).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(committedLegacy);
        start("protected");
        UUID key = UUID.randomUUID();
        byte[] saved = mvc.perform(editorPut(key, 1).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        String committed = snapshot();
        start("paused");
        mvc.perform(editorPut(key, 1).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(committed);
        start("protected");
        mvc.perform(editorPut(key, 1).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andExpect(content().bytes(saved));
        for (var request : List.of(legacyPut(), saveForm("1"))) {
            mvc.perform(request.with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAPER_LEGACY_WRITE_DISABLED"));
        }
        assertThat(snapshot()).isEqualTo(committed);
        assertThat(stock()).isEqualTo(17);
        assertThat(count("paper_logs")).isEqualTo(2);
    }

    @Test
    void revertingOnlyTheViewKeepsProtectedReplayAndDeniesLegacyWrites() throws Exception {
        start("protected", "v2");
        UUID key = UUID.randomUUID();
        byte[] saved = mvc.perform(editorPut(key, 0).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        String committed = snapshot();
        start("protected", "legacy");
        mvc.perform(get("/papers").with(as("ROLE_ADMIN"))).andExpect(view().name("papers/papers"))
                .andExpect(model().attribute("legacyPaperEditEnabled", false));
        for (var request : List.of(legacyPut(), saveForm("1"))) {
            mvc.perform(request.with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAPER_LEGACY_WRITE_DISABLED"));
        }
        mvc.perform(editorPut(key, 0).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andExpect(content().bytes(saved));
        assertThat(snapshot()).isEqualTo(committed);
    }

    @ParameterizedTest
    @CsvSource({"legacy, legacy, 200, 403", "legacy, paused, 503, 403", "legacy, protected, 409, 200",
            "v2, legacy, 200, 403", "v2, paused, 503, 403", "v2, protected, 409, 200"})
    void viewAndWriteModesAreIndependent(String viewMode, String mode, int legacyStatus, int protectedStatus)
            throws Exception {
        start(mode, viewMode);
        boolean legacyView = viewMode.equals("legacy");
        String before = snapshot();
        for (var route : Map.of("/papers", "papers/papers", "/", "papers/papers",
                "/papersKrilova", "papers/papers-krilova", "/papersMarksa", "papers/papers-marksa",
                "/searchPapers?name=Бумага&sort=0", "papers/papers").entrySet()) {
            var read = mvc.perform(get(route.getKey())).andExpect(status().isOk())
                    .andExpect(view().name(legacyView ? route.getValue() : "papers/v2/index"))
                    .andExpect(model().attribute("legacyPaperEditEnabled", mode.equals("legacy")))
                    .andExpect(model().attribute("paperCreateDeleteEnabled", !mode.equals("paused")));
            if (!legacyView) {
                read.andExpect(model().attribute("paperEditorEnabled", mode.equals("protected")));
            }
        }
        mvc.perform(legacyPut().with(as("ROLE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(editorPut(UUID.randomUUID(), 0).with(as("ROLE_ADMIN"))).andExpect(status().isForbidden());
        assertThat(snapshot()).isEqualTo(before);
        mvc.perform(legacyPut().with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().is(legacyStatus));
        mvc.perform(editorPut(UUID.randomUUID(), 0).with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().is(protectedStatus));
        if (mode.equals("paused")) {
            assertThat(snapshot()).isEqualTo(before);
        } else {
            assertThat(count("paper_logs")).isEqualTo(1);
            assertThat(count("paper_write_requests")).isEqualTo(mode.equals("protected") ? 1 : 0);
        }
    }

    @Test
    void deletingAnEditedPaperKeepsItsReceiptAndRejectsNewCommands() throws Exception {
        start("protected");
        UUID key = UUID.randomUUID();
        byte[] saved = mvc.perform(editorPut(key, 0).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        UUID deleteKey = UUID.randomUUID();
        mvc.perform(protectedDelete(deleteKey, 1, 1).with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isNoContent());
        String deleted = paperAndJournalSnapshot();
        mvc.perform(editorPut(key, 0).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isOk())
                .andExpect(content().bytes(saved));
        mvc.perform(editorPut(UUID.randomUUID(), 1).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(protectedDelete(deleteKey, 1, 1).with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(protectedDelete(UUID.randomUUID(), 1, 1).with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(paperAndJournalSnapshot()).isEqualTo(deleted);
        assertThat(count("papers")).isZero();
        assertThat(count("paper_logs")).isEqualTo(2);
        assertThat(count("paper_write_requests")).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "paused", "protected"})
    void catalogueFormsKeepRoleCsrfAndWriteModeRestrictions(String mode) throws Exception {
        start(mode, "v2");
        String before = snapshot();
        mvc.perform(catalogueCreate(null, "-1").with(as("ROLE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(catalogueCreate(null, "-1").with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(catalogueDelete(1).with(as("ROLE_SUPER_ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        mvc.perform(catalogueDelete(1).with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/api/paperLogs").with(as("ROLE_USER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/paperLogs").with(as("ROLE_ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/paperLogs").with(as("ROLE_SUPER_ADMIN"))).andExpect(status().isOk());
        assertThat(snapshot()).isEqualTo(before);

        var creation = mvc.perform(catalogueCreate(null, "-1").with(as("ROLE_ADMIN")).with(csrf()));
        if (mode.equals("paused")) {
            creation.andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PAPER_WRITES_PAUSED"));
            mvc.perform(catalogueDelete(1).with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PAPER_WRITES_PAUSED"));
            assertThat(snapshot()).isEqualTo(before);
            return;
        }
        byte[] body = creation.andExpect(status().isCreated()).andExpect(jsonPath("$.sheets").value(-1))
                .andExpect(jsonPath("$.officePaper.id").value(2)).andReturn().getResponse().getContentAsByteArray();
        int id = new ObjectMapper().readTree(body).get("id").asInt();
        mvc.perform(get("/api/papers/{id}", id)).andExpect(status().isOk()).andExpect(jsonPath("$.sheets").value(-1));
        if (mode.equals("protected")) {
            String afterCreation = snapshot();
            mvc.perform(catalogueDelete(id).with(as("ROLE_SUPER_ADMIN")).with(csrf()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAPER_LEGACY_WRITE_DISABLED"));
            assertThat(snapshot()).isEqualTo(afterCreation);
            return;
        }
        mvc.perform(catalogueDelete(id).with(as("ROLE_SUPER_ADMIN")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/papers/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(catalogueDelete(id).with(as("ROLE_SUPER_ADMIN")).with(csrf())).andExpect(status().isNotFound());
        assertThat(stock()).isEqualTo(20);
        assertThat(count("papers")).isEqualTo(1);
        assertThat(count("paper_write_requests")).isZero();
        mvc.perform(get("/api/paperLogs").with(as("ROLE_SUPER_ADMIN")))
                .andExpect(jsonPath("$[*].paperOld").value(org.hamcrest.Matchers.hasItem("Добавление")))
                .andExpect(jsonPath("$[*].paperUpdate").value(org.hamcrest.Matchers.hasItem("Удаление")))
                .andExpect(jsonPath("$[*].officePaperLog.id").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(2))));
        assertThat(count("paper_logs")).isEqualTo(2);
    }

    @Test
    void catalogueCreationCannotBeTurnedIntoALegacyEditAndValidatesInputs() throws Exception {
        start("legacy", "v2");
        String before = snapshot();
        mvc.perform(catalogueCreate("1", "20").with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.id").isString());
        mvc.perform(catalogueCreate("-1", "").with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.id").isString())
                .andExpect(jsonPath("$.fields.sheets").isString());
        mvc.perform(catalogueCreate(null, "2147483648").with(as("ROLE_ADMIN")).with(csrf()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields.sheets").isString());
        mvc.perform(post("/savePaper").queryParam("catalogueAction", "unknown").param("id", "1")
                        .with(as("ROLE_ADMIN")).with(csrf())).andExpect(status().isBadRequest());
        assertThat(snapshot()).isEqualTo(before);
    }

    private RequestPostProcessor as(String role) {
        var account = TestAccounts.account(1, "mode-test", role);
        when(context.getBean(UserRepository.class).findById(1L)).thenReturn(Optional.of(account));
        return user(new MyUserDetails(account));
    }

    private static MockHttpServletRequestBuilder legacyPut() {
        return put("/api/papers").contentType(MediaType.APPLICATION_JSON).content("""
                {"id":1,"cell":"A-01","name":"Бумага","density":300,"width":324,"height":487,
                 "sheets":1,"officePaper":{"id":1}}
                """);
    }

    private static MockHttpServletRequestBuilder saveForm(String id) {
        var request = post("/savePaper").param("cell", "A-01").param("name", "Бумага")
                .param("density", "300").param("width", "324").param("height", "487")
                .param("officeid", "1").param("sheets", "20").param("addSheets", "1");
        return id == null ? request : request.param("id", id);
    }

    private static MockHttpServletRequestBuilder catalogueCreate(String id, String sheets) {
        var request = post("/savePaper").queryParam("catalogueAction", "create")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("cell", "Б-01").param("name", "Бумага для проверки")
                .param("density", "300").param("width", "324").param("height", "487")
                .param("officeid", "2").param("sheets", sheets).param("addSheets", "0");
        return id == null ? request : request.param("id", id);
    }

    private static MockHttpServletRequestBuilder catalogueDelete(int id) {
        return post("/deletePaper").queryParam("catalogueAction", "delete")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("paperID", Integer.toString(id));
    }

    private static MockHttpServletRequestBuilder editorPut(UUID key, long version) {
        return put("/api/papers-v2/1").header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":\"" + version + "\",\"delta\":-4,\"expectedOfficeId\":1}");
    }

    private static MockHttpServletRequestBuilder protectedDelete(UUID key, long version, int officeId) {
        return delete("/api/papers-v2/1").header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":\"" + version + "\",\"expectedOfficeId\":" + officeId + "}");
    }

    private static int stock() { return jdbc.queryForObject("select sheets from papers where id=1", Integer.class); }
    private static int count(String table) { return jdbc.queryForObject("select count(*) from " + table, Integer.class); }
    private static String snapshot() throws Exception {
        return new ObjectMapper().findAndRegisterModules().writeValueAsString(List.of(
                jdbc.queryForList("select * from papers order by id"),
                jdbc.queryForList("select * from paper_logs order by id"),
                jdbc.queryForList("select * from paper_write_requests order by actor_id, operation_key"),
                jdbc.queryForList("select * from offices order by id")));
    }

    private static String paperAndJournalSnapshot() throws Exception {
        return new ObjectMapper().findAndRegisterModules().writeValueAsString(List.of(
                jdbc.queryForList("select * from papers order by id"),
                jdbc.queryForList("select * from paper_logs order by id"),
                jdbc.queryForList("select * from offices order by id")));
    }
}
