package com.zyumlik.springboot.alphaprintexpress;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.spi.PersistenceProvider;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.ProviderUtil;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only, fail-closed boundary immediately before Hibernate's bootstrap entry point. */
final class MySqlHibernateGuard implements BeanPostProcessor, Ordered {
    // A positive list deliberately also rejects new pool/provider namespaces and configuration files.
    // Extending this isolated test configuration requires reviewing this list, not silently ignoring keys.
    private static final Map<String, String> SAFE_VALUES = Map.ofEntries(
            Map.entry("hibernate.hbm2ddl.auto", "create-drop"),
            Map.entry("hibernate.dialect.storage_engine", "innodb"),
            Map.entry("hibernate.hbm2ddl.import_files", "mysql-it/users-name-unique.sql"),
            Map.entry("hibernate.hbm2ddl.halt_on_error", "true"),
            Map.entry("hibernate.implicit_naming_strategy", "org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy"),
            Map.entry("hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"),
            Map.entry("hibernate.connection.handling_mode", "DELAYED_ACQUISITION_AND_HOLD"),
            Map.entry("hibernate.cdi.extensions", "true"), // Spring ORM 6.1.4 HibernateJpaVendorAdapter default.
            Map.entry("hibernate.archive.scanner", "org.hibernate.boot.archive.scan.internal.DisabledScanner"),
            Map.entry("hibernate.show_sql", "false"),
            Map.entry("hibernate.format_sql", "false"));
    private static final Set<String> FRAMEWORK_OBJECTS = Set.of(
            "hibernate.resource.beans.container", "hibernate.transaction.jta.platform");
    private final ConfigurableEnvironment environment;
    private final ObjectProvider<MySqlDataSourceGuard> dataSource;
    // Negative tests put a non-networking tripwire here. It runs only AFTER all validation.
    private final Runnable beforeHibernate;
    final AtomicInteger finalChecks = new AtomicInteger();
    final AtomicInteger hibernateCalls = new AtomicInteger();

    MySqlHibernateGuard(ConfigurableEnvironment environment, ObjectProvider<MySqlDataSourceGuard> dataSource) {
        this(environment, dataSource, () -> { });
    }

    MySqlHibernateGuard(ConfigurableEnvironment environment, ObjectProvider<MySqlDataSourceGuard> dataSource,
                        Runnable beforeHibernate) {
        this.environment = environment;
        this.dataSource = dataSource;
        this.beforeHibernate = beforeHibernate;
    }

    @Override public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }

    @Override public Object postProcessBeforeInitialization(Object bean, String name) {
        if (bean instanceof LocalContainerEntityManagerFactoryBean factory) {
            checkEnvironment();
            var vendor = factory.getJpaVendorAdapter();
            PersistenceProvider delegate = factory.getPersistenceProvider();
            if (delegate == null && vendor != null) delegate = vendor.getPersistenceProvider();
            if (delegate == null || !delegate.getClass().getName().equals(
                    "org.springframework.orm.jpa.vendor.SpringHibernateJpaPersistenceProvider")) {
                throw rejected("unapproved PersistenceProvider");
            }
            factory.setPersistenceProvider(new GuardedProvider(delegate, dataSource.getObject()));
        }
        return bean;
    }

    private void checkEnvironment() {
        // Inspect names only: never bind, resolve, or print supplied credentials/property values.
        for (var source : environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String key : enumerable.getPropertyNames()) {
                    String normalized = normalize(key);
                    if (normalized.startsWith("springjpaproperties")) {
                        String setting = normalized.substring("springjpaproperties".length());
                        if (SAFE_VALUES.keySet().stream().noneMatch(s -> normalize(s).equals(setting))) {
                            throw rejected("Environment connection/extension property (normalized key): " + setting);
                        }
                    }
                    if (ormKey(key)) throw rejected("raw Hibernate/JPA Environment property: " + key);
                }
            }
        }
        // Hibernate merges these global sources independently of Spring/JpaProperties.
        // Reject resource presence before Hibernate Environment could load/log its contents.
        try {
            for (ClassLoader loader : new ClassLoader[]{Thread.currentThread().getContextClassLoader(),
                    MySqlHibernateGuard.class.getClassLoader(), org.hibernate.cfg.Environment.class.getClassLoader()}) {
                if (loader != null && loader.getResources("hibernate.properties").hasMoreElements()) {
                    throw rejected("classpath hibernate.properties is forbidden");
                }
            }
        } catch (IOException error) { throw rejected("cannot inspect Hibernate configuration resources"); }
        checkRawKeys(System.getProperties());
        checkRawKeys(org.hibernate.cfg.Environment.getProperties());
    }

    private static void checkRawKeys(Map<?, ?> properties) {
        for (Object key : properties.keySet()) {
            if (key instanceof String setting && ormKey(setting)) {
                throw rejected("global Hibernate/JPA property: " + setting);
            }
        }
    }

    private static boolean ormKey(String key) {
        String normalized = normalize(key);
        return normalized.startsWith("hibernate") || normalized.startsWith("jakartapersistence")
                || normalized.startsWith("javaxpersistence");
    }

    private static String normalize(String key) {
        return key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static void checkSettings(Map<?, ?> settings, String origin) {
        for (var entry : settings.entrySet()) {
            if (!(entry.getKey() instanceof String key)) throw rejected(origin + ": non-string key");
            String expected = SAFE_VALUES.get(key);
            if (expected != null) {
                Object value = entry.getValue();
                // Do not call toString() on arbitrary objects supplied by a customizer.
                String text = value instanceof String s ? s : value instanceof Boolean b ? b.toString()
                        : value instanceof org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode mode ? mode.name() : null;
                if (!expected.equals(text)) throw rejected(origin + ": unapproved value for " + key);
            } else if (FRAMEWORK_OBJECTS.contains(key)) {
                Object value = entry.getValue();
                Class<?> approved = key.equals("hibernate.resource.beans.container")
                        ? org.springframework.orm.hibernate5.SpringBeanContainer.class
                        : org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform.class;
                if (value == null || value.getClass() != approved) throw rejected(origin + ": unapproved framework object " + key);
            } else {
                throw rejected(origin + ": connection/extension property " + key);
            }
        }
    }

    private final class GuardedProvider implements PersistenceProvider {
        private final PersistenceProvider delegate;
        private final MySqlDataSourceGuard expected;
        GuardedProvider(PersistenceProvider delegate, MySqlDataSourceGuard expected) {
            this.delegate = delegate; this.expected = expected;
        }
        @Override public EntityManagerFactory createContainerEntityManagerFactory(PersistenceUnitInfo unit, Map properties) {
            finalChecks.incrementAndGet();
            checkEnvironment();
            // At this point AbstractEntityManagerFactoryBean has finished vendor-property merging.
            checkSettings(properties, "final Hibernate integration settings");
            checkSettings(unit.getProperties(), "PersistenceUnitInfo properties");
            if (unit.getNonJtaDataSource() != expected || unit.getJtaDataSource() != null
                    || unit.getTransactionType() != jakarta.persistence.spi.PersistenceUnitTransactionType.RESOURCE_LOCAL) {
                throw rejected("PersistenceUnitInfo must use the exact guarded Spring DataSource, RESOURCE_LOCAL");
            }
            String provider = unit.getPersistenceProviderClassName();
            if (provider != null && !provider.equals("org.hibernate.jpa.HibernatePersistenceProvider")) {
                throw rejected("unapproved PersistenceUnitInfo provider");
            }
            beforeHibernate.run();
            hibernateCalls.incrementAndGet();
            System.out.println("MYSQL_IT_HIBERNATE_SETTINGS_OK: final map and PersistenceUnitInfo verified before Hibernate bootstrap");
            return delegate.createContainerEntityManagerFactory(unit, properties);
        }
        @Override public EntityManagerFactory createEntityManagerFactory(String name, Map properties) {
            throw rejected("non-container JPA bootstrap forbidden");
        }
        @Override public void generateSchema(PersistenceUnitInfo unit, Map properties) {
            throw rejected("standalone schema bootstrap forbidden");
        }
        @Override public boolean generateSchema(String name, Map properties) {
            throw rejected("standalone schema bootstrap forbidden");
        }
        @Override public ProviderUtil getProviderUtil() { return delegate.getProviderUtil(); }
    }

    private static MySqlDataSourceGuard.UnsafeDataSourceException rejected(String reason) {
        return MySqlDataSourceGuard.unsafe("pre-Hibernate guard: " + reason);
    }
}
