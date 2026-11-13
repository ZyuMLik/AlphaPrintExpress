package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.PaperEditorActivation;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperWriteErrorHandler;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.StandardServletEnvironment;

@TestConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
@EnableMethodSecurity
@EnableJpaRepositories(basePackageClasses = PaperRepository.class,
        includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {PaperRepository.class, OfficeRepository.class, PaperLogsRepository.class}))
@Import({PapersV2LabController.class, PapersV2EditorLab.EditorModel.class, PapersV2EditorLab.CatalogueRead.class, PaperServiceImpl.class,
        OfficeServiceImpl.class, PaperEditorController.class, PaperWriteErrorHandler.class,
        PaperEditorActivation.class, PaperWriteService.class, PaperLogsServiceImpl.class,
        PaperEditorService.class, PaperOperationRepository.class, PapersV2EditorLab.SyntheticData.class})
public class PapersV2EditorLab {
    private static final String CATALOGUE = "/lab/papers-v2";
    private static final String CATALOGUE_API = "/api/papers";
    private static final String USER = "paper-lab";

    public static void main(String[] args) {
        if (System.getenv("PAPERS_EDITOR_LAB_PASSWORD") == null ||
                System.getenv("PAPERS_EDITOR_LAB_PASSWORD").isBlank()) {
            throw new IllegalStateException("Set a separate PAPERS_EDITOR_LAB_PASSWORD before starting the editor lab.");
        }
        boolean mvc = "true".equals(System.getenv("PAPERS_EDITOR_LAB_MVC"));
        String writeMode = mvc ? System.getenv().getOrDefault("PAPERS_EDITOR_LAB_WRITE_MODE", "protected") : "protected";
        boolean protectedMode = "protected".equals(writeMode);
        System.setProperty("spring.devtools.restart.enabled", "false");
        var environment = new StandardServletEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardServletEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardServletEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("papersV2EditorLab", Map.ofEntries(
                Map.entry("spring.config.location", "optional:classpath:/papers-v2-editor-no-config/"),
                Map.entry("server.address", "127.0.0.1"),
                Map.entry("server.port", System.getenv().getOrDefault("PAPERS_EDITOR_LAB_PORT", mvc ? "18084" : "18083")),
                Map.entry("spring.jpa.hibernate.ddl-auto", "validate"),
                Map.entry("spring.jpa.open-in-view", mvc),
                Map.entry("spring.sql.init.mode", "never"),
                Map.entry("spring.flyway.enabled", "false"),
                Map.entry("spring.liquibase.enabled", "false"),
                Map.entry("spring.devtools.add-properties", "false"),
                Map.entry("ape.papers.catalogue.interval-ms",
                        System.getenv().getOrDefault("PAPERS_EDITOR_LAB_SYNC_INTERVAL_MS", "300000")),
                Map.entry("APE_REMEMBER_ME_KEY", UUID.randomUUID().toString()),
                Map.entry("ape.papers.view-mode", System.getenv().getOrDefault("PAPERS_EDITOR_LAB_VIEW_MODE", "v2")),
                Map.entry("ape.papers.write-mode", writeMode),
                Map.entry("ape.papers.protected-editor.enabled", protectedMode),
                Map.entry("ape.papers.protected-editor.legacy-writers-drained", protectedMode))));
        var application = new SpringApplication(mvc ? PapersMvcLab.class : PapersV2EditorLab.class);
        application.setEnvironment(environment);
        application.run();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SyntheticData {
        @Bean(destroyMethod = "close")
        PaperWriteMySqlFixture syntheticDatabase() throws Exception {
            var mysql = new PaperWriteMySqlFixture();
            try (var migrationDataSource = mysql.dataSource()) {
                new ResourceDatabasePopulator(
                        new ClassPathResource("mysql-it/papers-legacy.sql"),
                        new FileSystemResource("db/migrations/papers/V1__add_paper_version.sql"),
                        new FileSystemResource("db/migrations/papers/V2__create_paper_write_requests.sql"),
                        new FileSystemResource("db/migrations/papers/V3__widen_paper_log_text.sql"),
                        new ClassPathResource("mysql-it/papers-v2-editor-seed.sql")).execute(migrationDataSource);
                return mysql;
            } catch (Exception failure) {
                try {
                    mysql.close();
                } catch (Exception cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
                throw failure;
            }
        }

        @Bean(destroyMethod = "close")
        HikariDataSource dataSource(PaperWriteMySqlFixture mysql) {
            return mysql.dataSource();
        }
    }

    @Bean
    PersistenceManagedTypes paperEntities() {
        return PersistenceManagedTypes.of(Paper.class.getName(), Office.class.getName(), PaperLogs.class.getName());
    }

    @Bean
    PasswordEncoder labPasswordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService labUser(PasswordEncoder encoder) {
        var account = TestAccounts.account(7, USER, "ROLE_ADMIN");
        account.setPassword(encoder.encode(System.getenv("PAPERS_EDITOR_LAB_PASSWORD")));
        var principal = new MyUserDetails(account);
        return username -> {
            if (USER.equals(username)) {
                return principal;
            }
            throw new UsernameNotFoundException("Unknown lab account");
        };
    }

    @Bean
    SecurityFilterChain labAccess(HttpSecurity http) throws Exception {
        String api = PaperEditorController.PATH + "/*";
        String[] readPaths = {CATALOGUE, CATALOGUE_API, "/css/papers-v2.css", "/js/papers-v2/**", "/js/request-feedback.js",
                "/img/papers-v2/**", "/favicon/favicon-32x32.png"};
        return http.csrf(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, readPaths).permitAll()
                        .requestMatchers(HttpMethod.HEAD, readPaths).permitAll()
                        .requestMatchers(HttpMethod.GET, api).hasAuthority("ROLE_ADMIN")
                        .requestMatchers(HttpMethod.HEAD, api).hasAuthority("ROLE_ADMIN")
                        .requestMatchers(HttpMethod.PUT, api).hasAuthority("ROLE_ADMIN")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        new AntPathRequestMatcher(PaperEditorController.PATH + "/**")))
                .formLogin(login -> login.defaultSuccessUrl(CATALOGUE, true).permitAll())
                .logout(logout -> logout.logoutSuccessUrl(CATALOGUE).permitAll())
                .build();
    }

    @RestController
    @TestComponent
    static class CatalogueRead {
        private final PaperService papers;

        CatalogueRead(PaperService papers) {
            this.papers = papers;
        }

        // The production controller also owns legacy write routes. The lab mirrors only its GET.
        @GetMapping(CATALOGUE_API)
        List<Paper> catalogue() {
            return papers.getAllPapers();
        }
    }

    @ControllerAdvice(assignableTypes = PapersV2LabController.class)
    static class EditorModel {
        private final OfficeService offices;
        private final int catalogueInterval;

        EditorModel(OfficeService offices, @Value("${ape.papers.catalogue.interval-ms:300000}") int catalogueInterval) {
            this.offices = offices;
            this.catalogueInterval = catalogueInterval;
        }

        @ModelAttribute("paperEditorEnabled")
        boolean enabled(HttpServletResponse response) {
            response.setHeader("X-APE-Papers-Editor-Lab", "synthetic");
            return true;
        }

        @ModelAttribute("paperEditorOffices")
        List<Office> offices() {
            return offices.getAllOffice();
        }

        @ModelAttribute("paperCatalogueSyncInterval")
        int catalogueInterval() {
            return catalogueInterval;
        }
    }
}
