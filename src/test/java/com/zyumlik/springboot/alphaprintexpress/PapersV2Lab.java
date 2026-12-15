package com.zyumlik.springboot.alphaprintexpress;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperServiceImpl;
import jakarta.servlet.DispatcherType;
import java.sql.SQLException;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.web.context.support.StandardServletEnvironment;

@TestConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration(exclude = UserDetailsServiceAutoConfiguration.class)
@EntityScan(basePackageClasses = Paper.class)
@EnableJpaRepositories(basePackageClasses = PaperRepository.class,
        includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {PaperRepository.class, OfficeRepository.class}))
@Import({PapersV2LabController.class, PaperServiceImpl.class, OfficeServiceImpl.class, PapersV2Lab.Access.class})
public class PapersV2Lab {
    private static final String CATALOG = "ape_local";

    public static void main(String[] args) {
        System.setProperty("spring.devtools.restart.enabled", "false");
        var environment = new StandardServletEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardServletEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardServletEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("papersV2Lab", Map.of(
                "spring.config.location", "optional:classpath:/papers-v2-lab-no-config/",
                "server.address", "127.0.0.1",
                "server.port", "18082",
                "spring.jpa.hibernate.ddl-auto", "none",
                "spring.jpa.open-in-view", "false",
                "spring.sql.init.mode", "never",
                "spring.flyway.enabled", "false",
                "spring.liquibase.enabled", "false",
                "spring.devtools.add-properties", "false",
                "spring.devtools.restart.enabled", "false")));

        var application = new SpringApplication(PapersV2Lab.class);
        application.setEnvironment(environment);
        application.run();
    }

    @Bean(destroyMethod = "close")
    HikariDataSource papersLabDataSource() {
        String url = jdbcUrl(System.getenv("PAPERS_LAB_DB_PORT"));
        String username = System.getenv("PAPERS_LAB_DB_USER");
        String password = System.getenv("PAPERS_LAB_DB_PASSWORD");
        if (username == null || username.isBlank() || password == null) {
            throw new IllegalStateException("Set PAPERS_LAB_DB_USER and PAPERS_LAB_DB_PASSWORD for local MySQL.");
        }

        var config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setReadOnly(true);
        config.setConnectionInitSql("SET SESSION TRANSACTION READ ONLY");
        config.setInitializationFailTimeout(-1);
        config.setConnectionTimeout(4_000);
        config.setMaximumPoolSize(3);

        var pool = new HikariDataSource(config);
        try (var connection = pool.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT DATABASE(), @@session.transaction_read_only")) {
            if (result.next() && CATALOG.equals(result.getString(1)) && result.getBoolean(2)) {
                return pool;
            }
        } catch (SQLException ex) {
            pool.close();
            throw new IllegalStateException("Local MySQL preflight failed. Check the ape_local connection and account.");
        }

        pool.close();
        throw new IllegalStateException("Local MySQL preflight requires the ape_local catalog and a read-only session.");
    }

    static String jdbcUrl(String configuredPort) {
        String portText = configuredPort == null ? "3306" : configuredPort;
        if (!portText.matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("PAPERS_LAB_DB_PORT must be a TCP port number.");
        }
        int port = Integer.parseInt(portText);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("PAPERS_LAB_DB_PORT must be between 1 and 65535.");
        }
        return "jdbc:mysql://127.0.0.1:" + port + "/" + CATALOG
                + "?allowPublicKeyRetrieval=true&connectTimeout=3000";
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Access {
        private static final String[] READ_PATHS = {"/lab/papers-v2", "/css/papers-v2.css",
                "/js/papers-v2/navigation.js", "/js/papers-v2/ui.js",
                "/img/papers-v2/**", "/favicon/favicon-32x32.png"};

        @Bean
        SecurityFilterChain papersLabSecurity(HttpSecurity http) throws Exception {
            return http.csrf(Customizer.withDefaults())
                    .authorizeHttpRequests(auth -> auth
                            .requestMatchers(new AndRequestMatcher(
                                    new DispatcherTypeRequestMatcher(DispatcherType.ERROR),
                                    new AntPathRequestMatcher("/error"))).permitAll()
                            .requestMatchers(HttpMethod.GET, READ_PATHS).permitAll()
                            .requestMatchers(HttpMethod.HEAD, READ_PATHS).permitAll()
                            .anyRequest().denyAll())
                    .build();
        }
    }
}
