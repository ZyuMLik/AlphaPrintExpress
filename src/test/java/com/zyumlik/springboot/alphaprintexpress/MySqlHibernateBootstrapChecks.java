package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;

/** Real Boot/ORM bootstrap with a fail-safe handoff tripwire: negative cases cannot reach Hibernate. */
final class MySqlHibernateBootstrapChecks {
    private static final String URL = "jdbc:ape-forbidden://127.0.0.1:1/never_connect";
    private static final List<String> KEYS = List.of(
            "hibernate.connection.url", "jakarta.persistence.jdbc.url", "javax.persistence.jdbc.url",
            "hibernate.connection.datasource", "hibernate.connection.provider_class",
            "jakarta.persistence.nonJtaDataSource", "jakarta.persistence.jtaDataSource",
            "javax.persistence.nonJtaDataSource", "javax.persistence.jtaDataSource",
            "hibernate.connection_provider.injection_data", "hibernate.multi_tenant_connection_provider",
            "hibernate.hikari.jdbcUrl", "hibernate.c3p0.jdbcUrl", "hibernate.proxool.xml",
            "hibernate.vibur.jdbcUrl", "hibernate.agroal.jdbcUrl", "hibernate.jndi.url",
            "hibernate.ejb.cfgfile", "hibernate.integrator_provider", "hibernate.connection.driver_class",
            "jakarta.persistence.schema-generation.connection", "javax.persistence.schema-generation.connection",
            "hibernate.future_pool.url");

    static Stream<Arguments> attempts() {
        return Stream.concat(KEYS.stream().flatMap(key -> Stream.of(
                        Arguments.of("environment", key), Arguments.of("final-map", key))),
                Stream.of(Arguments.of("normalized-environment", "hibernate.connection.url"),
                        Arguments.of("global", "hibernate.connection.url"),
                        Arguments.of("provider-instance", "hibernate.connection.provider_class"),
                        Arguments.of("provider-class", "hibernate.connection.provider_class"),
                        Arguments.of("datasource-instance", "hibernate.connection.datasource"),
                        Arguments.of("persistence-unit", "jakarta.persistence.jdbc.url"),
                        Arguments.of("persistence-unit", "javax.persistence.jdbc.url"),
                        Arguments.of("unit-non-jta", "PersistenceUnitInfo.nonJtaDataSource"),
                        Arguments.of("unit-jta", "PersistenceUnitInfo.jtaDataSource"),
                        Arguments.of("vendor-adapter", "jakarta.persistence.jdbc.url"),
                        Arguments.of("safe-map-tripwire", "none")));
    }

    static void reproduceUrlPrecedenceWithoutNetworkOrDdl() throws Exception {
        var attempts = new AtomicInteger();
        var springDataSourceCalls = new AtomicInteger();
        var driver = new TrapDriver(attempts);
        DriverManager.registerDriver(driver);
        var factory = new LocalContainerEntityManagerFactoryBean();
        try {
            // Deliberately no guard for this control. BOTH possible sources are non-networking traps.
            factory.setDataSource(new org.springframework.jdbc.datasource.AbstractDataSource() {
                @Override public Connection getConnection() {
                    springDataSourceCalls.incrementAndGet(); throw new AssertionError("Spring DataSource selected");
                }
                @Override public Connection getConnection(String user, String password) { return getConnection(); }
            });
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setManagedTypes(PersistenceManagedTypes.of(MyUser.class.getName()));
            factory.setJpaPropertyMap(Map.of("hibernate.connection.url", URL, "hibernate.hbm2ddl.auto", "none"));
            assertThatThrownBy(factory::afterPropertiesSet).hasStackTraceContaining("Synthetic alternative JDBC tripwire");
            assertThat(attempts.get()).as("real Hibernate selects URL instead of Spring DataSource").isPositive();
            assertThat(springDataSourceCalls.get()).isZero();
            System.out.println("MYSQL_IT_BYPASS_REPRODUCED_SAFELY: real Hibernate selected integration URL, synthetic driver invoked, sockets=0, DDL=none");
        } finally {
            factory.destroy();
            DriverManager.deregisterDriver(driver);
        }
    }

    static void rejectsBeforeHibernate(MySqlDataSourceGuard approved, String route, String key) throws Exception {
        var handoffs = new AtomicInteger();
        var jdbcAttempts = new AtomicInteger();
        var datasourceAttempts = new AtomicInteger();
        var providerAttempts = new AtomicInteger();
        var trapDriver = new TrapDriver(jdbcAttempts);
        DriverManager.registerDriver(trapDriver);
        String oldGlobal = null;
        boolean globalChanged = false;
        try (var negative = new AnnotationConfigApplicationContext()) {
            Map<String, Object> properties = new HashMap<>();
            properties.put("spring.jpa.hibernate.ddl-auto", "create-drop");
            // No SpringApplication/ConfigData loader: application.properties is never consulted.
            negative.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-only", properties));
            var trapDataSource = new org.springframework.jdbc.datasource.AbstractDataSource() {
                @Override public Connection getConnection() {
                    datasourceAttempts.incrementAndGet(); throw new AssertionError("Alternative DataSource invoked");
                }
                @Override public Connection getConnection(String user, String password) { return getConnection(); }
            };
            Object value = switch (route) {
                case "provider-instance" -> new TrapProvider(providerAttempts);
                case "provider-class" -> TrapProvider.class;
                case "datasource-instance" -> trapDataSource;
                default -> key.equals("hibernate.connection.provider_class") ? TrapProvider.class.getName()
                        : key.equals("hibernate.connection.driver_class") ? TrapDriver.class.getName() : URL;
            };
            switch (route) {
                case "environment" -> properties.put("spring.jpa.properties." + key, value);
                case "normalized-environment" -> properties.put("SPRING_JPA_PROPERTIES_HIBERNATE_CONNECTION_URL", value);
                case "global" -> {
                    oldGlobal = System.setProperty(key, URL); globalChanged = true;
                }
                case "final-map", "provider-instance", "provider-class", "datasource-instance" ->
                        negative.registerBean("injectedFinalProperties", HibernatePropertiesCustomizer.class,
                                () -> settings -> settings.put(key, value));
                default -> { }
            }
            negative.registerBean("dataSource", MySqlDataSourceGuard.class, () -> approved,
                    definition -> definition.setDestroyMethodName("")); // Borrowed parent pool: never close it here.
            negative.registerBean(PersistenceManagedTypes.class, () -> PersistenceManagedTypes.of(MyUser.class.getName()));
            var guard = new MySqlHibernateGuard(negative.getEnvironment(),
                    negative.getBeanFactory().getBeanProvider(MySqlDataSourceGuard.class), () -> {
                        handoffs.incrementAndGet();
                        throw new HandoffTripwire(); // No network or DDL even if validation regresses.
                    });
            negative.registerBean("hibernateGuard", MySqlHibernateGuard.class, () -> guard);
            negative.registerBean("unitOrVendorInjection", BeanPostProcessor.class, () -> new BeanPostProcessor() {
                @Override public Object postProcessBeforeInitialization(Object bean, String name) {
                    if (bean instanceof LocalContainerEntityManagerFactoryBean factory) {
                        switch (route) {
                            case "persistence-unit" -> factory.setPersistenceUnitPostProcessors(unit -> unit.getProperties().put(key, value));
                            case "unit-non-jta" -> factory.setDataSource(trapDataSource);
                            case "unit-jta" -> factory.setJtaDataSource(trapDataSource);
                            case "vendor-adapter" -> factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter() {
                                @Override public Map<String, Object> getJpaPropertyMap(jakarta.persistence.spi.PersistenceUnitInfo unit) {
                                    var settings = new HashMap<>(super.getJpaPropertyMap(unit));
                                    settings.put(key, value); return settings;
                                }
                            });
                            default -> { }
                        }
                    }
                    return bean;
                }
            });
            negative.register(HibernateJpaAutoConfiguration.class);
            if (route.equals("safe-map-tripwire")) {
                // Positive control: proves the sentinel is on the actual Boot/ORM provider handoff path.
                assertThatThrownBy(negative::refresh).hasRootCauseInstanceOf(HandoffTripwire.class);
                assertThat(handoffs.get()).isEqualTo(1);
                assertThat(guard.finalChecks.get()).isEqualTo(1);
            } else {
                assertThatThrownBy(negative::refresh)
                        .hasRootCauseInstanceOf(MySqlDataSourceGuard.UnsafeDataSourceException.class)
                        .hasStackTraceContaining("pre-Hibernate guard");
                assertThat(handoffs.get()).as("no handoff to Hibernate bootstrap").isZero();
                boolean early = Set.of("environment", "normalized-environment", "global").contains(route);
                assertThat(guard.finalChecks.get()).as("final provider map checked for non-Environment injection")
                        .isEqualTo(early ? 0 : 1);
            }
            assertThat(guard.hibernateCalls.get()).as("native EntityManagerFactory creation never called").isZero();
            assertThat(jdbcAttempts.get()).as("no alternative Driver.connect calls").isZero();
            assertThat(datasourceAttempts.get()).as("no alternative DataSource.getConnection calls").isZero();
            assertThat(providerAttempts.get()).as("no alternative ConnectionProvider.getConnection calls").isZero();
            assertThat(negative.getBeanFactory().containsSingleton("entityManagerFactory")).isFalse();
            System.out.println("MYSQL_IT_HIBERNATE_BOOTSTRAP_CHECK: route=" + route + ", key=" + key
                    + ", finalChecks=" + guard.finalChecks.get() + ", Hibernate=0, alternativeJDBC=0");
        } finally {
            if (globalChanged) {
                if (oldGlobal == null) System.clearProperty(key); else System.setProperty(key, oldGlobal);
            }
            DriverManager.deregisterDriver(trapDriver);
        }
    }

    private static final class HandoffTripwire extends IllegalStateException { }

    /** Synthetic JDBC scheme; this driver cannot open any socket. */
    public static final class TrapDriver implements Driver {
        private final AtomicInteger attempts;
        public TrapDriver() { this(new AtomicInteger()); }
        TrapDriver(AtomicInteger attempts) { this.attempts = attempts; }
        @Override public Connection connect(String url, Properties properties) throws SQLException {
            if (!acceptsURL(url)) return null;
            attempts.incrementAndGet(); throw new SQLException("Synthetic alternative JDBC tripwire");
        }
        @Override public boolean acceptsURL(String url) { return url != null && url.startsWith("jdbc:ape-forbidden:"); }
        @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
        @Override public int getMajorVersion() { return 1; }
        @Override public int getMinorVersion() { return 0; }
        @Override public boolean jdbcCompliant() { return false; }
        @Override public java.util.logging.Logger getParentLogger() { return java.util.logging.Logger.getGlobal(); }
    }

    public static final class TrapProvider implements ConnectionProvider {
        private final AtomicInteger attempts;
        public TrapProvider() { this(new AtomicInteger()); }
        TrapProvider(AtomicInteger attempts) { this.attempts = attempts; }
        @Override public Connection getConnection() { attempts.incrementAndGet(); throw new AssertionError("Alternative provider invoked"); }
        @Override public void closeConnection(Connection connection) { throw new AssertionError("Alternative provider invoked"); }
        @Override public boolean supportsAggressiveRelease() { return false; }
        @Override public boolean isUnwrappableAs(Class<?> type) { return false; }
        @Override public <T> T unwrap(Class<T> type) { throw new AssertionError("Alternative provider invoked"); }
    }
}
