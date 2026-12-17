package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import java.util.Set;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Run through addressed Failsafe goals in mysql-it. Docker absence must fail, never skip. */
@org.springframework.test.context.ActiveProfiles("mysql-it")
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.TestExecutionListeners(listeners = SuperAdminMySqlIT.LifecycleVerification.class,
        mergeMode = org.springframework.test.context.TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc(
        print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@SpringBootTest(classes = SuperAdminMySqlIT.Configuration.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {"spring.config.location=optional:classpath:/isolated-mysql-it/", "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.properties.hibernate.dialect.storage_engine=innodb", "spring.jpa.open-in-view=false",
                "spring.jpa.properties.hibernate.hbm2ddl.import_files=mysql-it/users-name-unique.sql",
                "spring.jpa.properties.hibernate.hbm2ddl.halt_on_error=true", "APE_REMEMBER_ME_KEY=test-only-mysql-it"})
class SuperAdminMySqlIT {
    @Autowired ManagedMySql mysql;
    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @Profile("mysql-it")
    @EnableAutoConfiguration
    @EnableJpaRepositories(basePackageClasses = UserRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRepository.class))
    @EnableMethodSecurity
    @EnableAspectJAutoProxy
    @Import({LoginService.class,
            com.zyumlik.springboot.alphaprintexpress.controller.LoginController.class,
            com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig.class})
    static class Configuration {
        @Bean
        @org.springframework.boot.testcontainers.service.connection.ServiceConnection
        ManagedMySql mysql() { return new ManagedMySql(); }
        @Bean(destroyMethod = "close")
        MySqlDataSourceGuard dataSource(ManagedMySql mysql, org.springframework.core.env.Environment environment) {
            return MySqlDataSourceGuard.create(mysql, environment);
        }
        @Bean static MySqlHibernateGuard hibernateGuard(org.springframework.core.env.ConfigurableEnvironment environment,
                org.springframework.beans.factory.ObjectProvider<MySqlDataSourceGuard> dataSource) {
            return new MySqlHibernateGuard(environment, dataSource);
        }
        @Bean SaveBarrier saveBarrier() { return new SaveBarrier(); }
        @Bean org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes managedTypes() {
            return org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes.of(MyUser.class.getName());
        }
    }

    /** Test-only scheduling hook; proceeds through the real repository and exception translation. */
    @org.aspectj.lang.annotation.Aspect
    @org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
    static class SaveBarrier {
        @Autowired JdbcTemplate jdbc;
        volatile CyclicBarrier barrier;
        final Set<Long> connections = ConcurrentHashMap.newKeySet();
        final java.util.concurrent.atomic.AtomicInteger duplicateFailures = new java.util.concurrent.atomic.AtomicInteger();
        @org.aspectj.lang.annotation.Around("execution(* org.springframework.data.jpa.repository.JpaRepository+.saveAndFlush(..))")
        Object save(org.aspectj.lang.ProceedingJoinPoint invocation) throws Throwable {
            if (barrier != null && invocation.getArgs()[0] instanceof MyUser user && "shared-login".equals(user.getName())) {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                        .as("both contenders reach the barrier inside a real transaction").isTrue();
                connections.add(jdbc.queryForObject("select connection_id()", Long.class));
                barrier.await(10, TimeUnit.SECONDS);
            }
            try { return invocation.proceed(); }
            catch (Throwable error) {
                for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                    if (cause instanceof java.sql.SQLException sql && sql.getErrorCode() == 1062
                            && "23000".equals(sql.getSQLState())) {
                        duplicateFailures.incrementAndGet(); break;
                    }
                }
                throw error;
            }
        }
    }

    /** Spring Boot starts container beans first and destroys them after JPA/Hikari. */
    static class ManagedMySql extends MySQLContainer<ManagedMySql> {
        jakarta.persistence.EntityManagerFactory observedJpa;
        com.zaxxer.hikari.HikariDataSource observedPool;
        boolean closedInOrder;
        boolean schemaDroppedBeforeStop;
        String observedContainerId;
        java.util.List<String> observedVolumes;
        ManagedMySql() {
            super("mysql:5.7.42");
            withDatabaseName("ape_security_test").withUsername("ape_test").withPassword("test-only-container-password")
                    .withCommand("--default-storage-engine=InnoDB", "--transaction-isolation=REPEATABLE-READ");
        }
        @Override public void start() {
            super.start();
            try {
                // MySQL 5.7 requires PROCESS for innodb_lock_waits/innodb_trx observation.
                // Only this disposable container's synthetic account is granted the privilege.
                var grant = execInContainer("sh", "-c", "MYSQL_PWD=\"$MYSQL_ROOT_PASSWORD\" exec mysql -uroot -e \"GRANT PROCESS ON *.* TO 'ape_test'@'%'\"");
                if (grant.getExitCode() != 0) throw new IllegalStateException("Cannot grant test lock-observer privilege");
            } catch (java.io.IOException error) {
                throw new IllegalStateException("Cannot configure test lock observer", error);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Test lock observer interrupted", error);
            }
        }
        @Override public void stop() {
            try {
              if (observedJpa != null && observedPool != null) {
                closedInOrder = !observedJpa.isOpen() && observedPool.isClosed() && isRunning();
                try (var connection = java.sql.DriverManager.getConnection(getJdbcUrl(), getUsername(), getPassword());
                     var statement = connection.createStatement();
                     var result = statement.executeQuery("select count(*) from information_schema.TABLES where TABLE_SCHEMA='ape_security_test' and TABLE_NAME='users'")) {
                    schemaDroppedBeforeStop = result.next() && result.getInt(1) == 0;
                } catch (java.sql.SQLException error) { schemaDroppedBeforeStop = false; }
              }
            } finally { super.stop(); }
        }
    }

    public static class LifecycleVerification extends org.springframework.test.context.support.AbstractTestExecutionListener {
        private static final String KEY = LifecycleVerification.class.getName();
        // afterTestClass runs in reverse order: DirtiesContext (3000) closes the context first.
        @Override public int getOrder() { return 1999; }
        @Override public void beforeTestClass(org.springframework.test.context.TestContext testContext) throws Exception {
            var application = testContext.getApplicationContext();
            var fixture = application.getBean(ManagedMySql.class);
            fixture.observedJpa = application.getBean(jakarta.persistence.EntityManagerFactory.class);
            fixture.observedPool = application.getBean(javax.sql.DataSource.class).unwrap(com.zaxxer.hikari.HikariDataSource.class);
            fixture.observedContainerId = fixture.getContainerId();
            fixture.observedVolumes = fixture.getContainerInfo().getMounts().stream()
                    .map(com.github.dockerjava.api.command.InspectContainerResponse.Mount::getName)
                    .filter(java.util.Objects::nonNull).toList();
            testContext.setAttribute(KEY, fixture);
        }
        @Override public void afterTestClass(org.springframework.test.context.TestContext testContext) {
            var fixture = (ManagedMySql) testContext.getAttribute(KEY);
            if (fixture == null) return; // Context startup failure is reported by Spring itself.
            assertThat(fixture.closedInOrder).as("JPA and Hikari close before MySQL stops").isTrue();
            assertThat(fixture.schemaDroppedBeforeStop).as("Hibernate drops users while MySQL is still running").isTrue();
            assertThat(fixture.isRunning()).as("Spring removes its container").isFalse();
            assertThatThrownBy(() -> fixture.getDockerClient().inspectContainerCmd(fixture.observedContainerId).exec())
                    .isInstanceOf(com.github.dockerjava.api.exception.NotFoundException.class);
            for (String volume : fixture.observedVolumes) {
                assertThatThrownBy(() -> fixture.getDockerClient().inspectVolumeCmd(volume).exec())
                        .isInstanceOf(com.github.dockerjava.api.exception.NotFoundException.class);
            }
            System.out.println("MYSQL_IT_LIFECYCLE_OK: JPA closed, Hikari closed, users dropped, container and own volumes removed");
        }
    }
    // Calls the real Spring Data repository. Spy only records lock acquisition order.
    @org.springframework.boot.test.mock.mockito.SpyBean UserRepository repository;
    @Autowired LoginService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired javax.sql.DataSource dataSource;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired SaveBarrier saveBarrier;
    MyUser a, b;
    @BeforeEach void setup() {
        // Check the actual connection before any destructive fixture cleanup.
        assertThat(context.getBeansOfType(AlphaPrintExpressApplication.class)).isEmpty();
        assertThat(mysql.isRunning()).isTrue();
        assertThat(mysql.getHost()).isIn("localhost", "127.0.0.1", "::1");
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith(mysql.getJdbcUrl().split("\\?")[0]);
            assertThat(connection.getCatalog()).isEqualTo("ape_security_test");
            assertThat(connection.getTransactionIsolation()).isEqualTo(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        } catch (java.sql.SQLException ex) { throw new AssertionError("Cannot verify isolated connection", ex); }
        assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("5.7.42");
        assertThat(jdbc.queryForObject("select ENGINE from information_schema.TABLES where TABLE_SCHEMA=database() and TABLE_NAME='users'", String.class)).isEqualTo("InnoDB");
        var index = jdbc.queryForList("select NON_UNIQUE, SEQ_IN_INDEX, COLUMN_NAME, SUB_PART, INDEX_TYPE from information_schema.STATISTICS where TABLE_SCHEMA=database() and TABLE_NAME='users' and INDEX_NAME='users_pk' order by SEQ_IN_INDEX");
        assertThat(index).hasSize(1);
        assertThat(((Number) index.get(0).get("NON_UNIQUE")).intValue()).isZero();
        assertThat(((Number) index.get(0).get("SEQ_IN_INDEX")).intValue()).isEqualTo(1);
        assertThat(index.get(0).get("COLUMN_NAME")).isEqualTo("name");
        assertThat(index.get(0).get("SUB_PART")).isNull();
        assertThat(index.get(0).get("INDEX_TYPE")).isEqualTo("BTREE");
        repository.deleteAll();
        a = save("a"); b = save("b");
    }
    MyUser save(String name) {
        MyUser account = TestAccounts.account(0, name, "ROLE_SUPER_ADMIN");
        return repository.saveAndFlush(account);
    }
    void authenticate(MyUser account) {
        var principal = new MyUserDetails(account);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }
    UserEditRequest demotion(String name) {
        var request = new UserEditRequest(); request.setName(name); request.setRoles(Set.of("ROLE_USER")); return request;
    }
    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); }

    @ParameterizedTest @ValueSource(strings = {"demote", "delete", "mixed"})
    void mutualOperationsNeverRemoveBothSuperAdmins(String operation) throws Exception {
        MyUser beforeA = snapshot(a), beforeB = snapshot(b);
        var firstHoldsLocks = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var secondEntered = new CountDownLatch(1);
        var firstConnection = new java.util.concurrent.atomic.AtomicLong();
        var secondConnection = new java.util.concurrent.atomic.AtomicLong();
        var firstCompletion = new java.util.concurrent.atomic.AtomicInteger(-1);
        var secondCompletion = new java.util.concurrent.atomic.AtomicInteger(-1);
        var threadNumber = new java.util.concurrent.atomic.AtomicInteger();
        var pool = Executors.newFixedThreadPool(2, runnable -> new Thread(runnable, "ape-mutual-" + threadNumber.incrementAndGet()));
        try {
            Future<?> first = pool.submit(() -> {
                authenticate(a);
                try {
                    new TransactionTemplate(transactions).executeWithoutResult(status -> {
                        recordCompletion(firstCompletion);
                        firstConnection.set(((Number) em.createNativeQuery("select connection_id()").getSingleResult()).longValue());
                        if ("delete".equals(operation)) service.deleteUser(b.getId());
                        else service.editUser(b.getId(), demotion("demoted-by-first"));
                        // Service has flushed, but the surrounding transaction retains both locks.
                        firstHoldsLocks.countDown();
                        await(releaseFirst);
                    });
                } finally { firstHoldsLocks.countDown(); SecurityContextHolder.clearContext(); }
            });
            await(firstHoldsLocks);
            if (first.isDone()) first.get(); // Surface a first-transaction failure immediately.
            Future<AccessDeniedException> second = pool.submit(() -> {
                authenticate(beforeB); // Deliberately stale principal with SUPER_ADMIN.
                try {
                    new TransactionTemplate(transactions).executeWithoutResult(status -> {
                        recordCompletion(secondCompletion);
                        secondConnection.set(((Number) em.createNativeQuery("select connection_id()").getSingleResult()).longValue());
                        secondEntered.countDown();
                        if ("demote".equals(operation)) service.editUser(a.getId(), demotion("second-must-not-persist"));
                        else service.deleteUser(a.getId());
                    });
                    throw new AssertionError("Revoked initiator unexpectedly committed");
                } catch (AccessDeniedException denied) { return denied; }
                finally { secondEntered.countDown(); SecurityContextHolder.clearContext(); }
            });
            await(secondEntered);
            var wait = observeLockWait(secondConnection.get(), firstConnection.get(), first, second);
            assertThat(wait.get("trx_state")).isEqualTo("LOCK WAIT");
            assertThat(wait.get("lock_table").toString()).contains("ape_security_test", "users");
            assertThat(wait.get("lock_index")).isEqualTo("PRIMARY");
            assertThat(second.isDone()).as("second transaction is waiting inside MySQL").isFalse();
            releaseFirst.countDown();
            first.get(15, TimeUnit.SECONDS);
            assertThat(second.get(15, TimeUnit.SECONDS).getMessage()).isEqualTo("Полномочия инициатора отозваны");
            assertThat(firstCompletion.get()).isEqualTo(org.springframework.transaction.support.TransactionSynchronization.STATUS_COMMITTED);
            assertThat(secondCompletion.get()).isEqualTo(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            assertSameFields(beforeA, repository.findById((long) a.getId()).orElseThrow());
            if ("delete".equals(operation)) {
                assertThat(repository.findById((long) b.getId())).isEmpty();
                assertThat(repository.count()).isEqualTo(1);
            } else {
                MyUser expected = snapshot(beforeB);
                expected.setName("demoted-by-first"); expected.setRoles("ROLE_USER");
                assertSameFields(expected, repository.findById((long) b.getId()).orElseThrow());
                assertThat(repository.count()).isEqualTo(2);
            }
            assertThat(repository.findAll().stream().filter(u -> u.getRoles().contains("ROLE_SUPER_ADMIN")).count()).isEqualTo(1);
            System.out.println("MYSQL_IT_LOCK_WAIT_OK: scenario=" + operation + ", waiter=" + secondConnection.get()
                    + ", blocker=" + firstConnection.get() + ", waiting_trx=" + wait.get("waiting_trx_id")
                    + ", blocking_trx=" + wait.get("blocking_trx_id") + ", state=LOCK WAIT, index=PRIMARY"
                    + ", first=COMMITTED, second=ROLLED_BACK");
        } finally { releaseFirst.countDown(); pool.shutdownNow(); pool.awaitTermination(5, TimeUnit.SECONDS); }
    }

    private java.util.Map<String, Object> observeLockWait(long waiter, long blocker, Future<?> first, Future<?> second) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            // Also idle before the FIRST read: pooled connection IDs can be reused by the
            // next scenario, and a cached wait from the preceding scenario is not evidence.
            // MySQL 5.7 trx0i_s.cc requires >100 ms since the last cache read.
            Thread.sleep(200);
            var waits = jdbc.queryForList("select r.trx_id as waiting_trx_id, b.trx_id as blocking_trx_id, r.trx_state, l.lock_table, l.lock_index from information_schema.innodb_lock_waits w "
                    + "join information_schema.innodb_trx r on r.trx_id=w.requesting_trx_id "
                    + "join information_schema.innodb_trx b on b.trx_id=w.blocking_trx_id "
                    + "join information_schema.innodb_locks l on l.lock_id=w.requested_lock_id "
                    + "where r.trx_mysql_thread_id=? and b.trx_mysql_thread_id=?", waiter, blocker);
            if (!waits.isEmpty()) return waits.get(0);
            if (first.isDone()) { first.get(); throw new AssertionError("First transaction released its locks too early"); }
            if (second.isDone()) throw new AssertionError("Second transaction finished instead of waiting: " + second.get());
        } while (System.nanoTime() < deadline);
        throw new AssertionError("MySQL did not report lock wait: waiter=" + waiter + ", blocker=" + blocker
                + ", transactions=" + jdbc.queryForList("select trx_id, trx_state, trx_mysql_thread_id from information_schema.innodb_trx")
                + ", waits=" + jdbc.queryForList("select requesting_trx_id, blocking_trx_id from information_schema.innodb_lock_waits")
                + ", process=" + jdbc.queryForList("select ID, COMMAND, STATE from information_schema.PROCESSLIST where ID in (" + waiter + "," + blocker + ")"));
    }

    private static void await(CountDownLatch latch) {
        try { if (!latch.await(20, TimeUnit.SECONDS)) throw new AssertionError("Transaction coordination timed out"); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
    }

    private static void recordCompletion(java.util.concurrent.atomic.AtomicInteger completion) {
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { completion.set(status); }
                });
    }

    private static MyUser snapshot(MyUser source) {
        MyUser copy = TestAccounts.account(source.getId(), source.getName(), source.getRoles());
        copy.setPassword(source.getPassword()); return copy;
    }

    private static void assertSameFields(MyUser expected, MyUser actual) {
        assertThat(actual.getId()).isEqualTo(expected.getId());
        assertThat(actual.getName()).isEqualTo(expected.getName());
        assertThat(actual.getRoles()).isEqualTo(expected.getRoles());
        assertThat(actual.getPassword().equals(expected.getPassword())).as("stored password unchanged").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"external-url", "external-jndi", "external-hikari-url", "container-id", "pool-url", "catalog"})
    void unsafeDataSourceFailsBeforeHibernateCanExecuteDdl(String attempt) {
        long creates = ddlCounter("Com_create_table"), drops = ddlCounter("Com_drop_table");
        var ormStarted = new java.util.concurrent.atomic.AtomicInteger();
        try (var negative = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            negative.registerBean("dataSource", MySqlDataSourceGuard.class, () -> {
                var environment = new org.springframework.mock.env.MockEnvironment();
                switch (attempt) {
                    case "external-url" -> environment.withProperty("spring.datasource.url", "jdbc:mysql://127.0.0.1:1/not_test");
                    case "external-jndi" -> environment.withProperty("spring.datasource.jndi-name", "not-a-test-datasource");
                    case "external-hikari-url" -> environment.withProperty("spring.datasource.hikari.jdbc-url", "jdbc:mysql://127.0.0.1:1/not_test");
                    default -> { }
                }
                if (attempt.startsWith("external-")) return MySqlDataSourceGuard.create(mysql, environment);
                var candidate = MySqlDataSourceGuard.poolFor(mysql);
                if ("pool-url".equals(attempt)) candidate.setJdbcUrl("jdbc:mysql://127.0.0.1:1/not_test");
                if ("catalog".equals(attempt)) candidate.setCatalog("information_schema");
                return MySqlDataSourceGuard.checked(mysql,
                        "container-id".equals(attempt) ? "not-the-test-container" : mysql.getContainerId(), candidate);
            });
            negative.registerBean("entityManagerFactory", org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean.class, () -> {
                ormStarted.incrementAndGet();
                var factory = new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();
                factory.setDataSource(negative.getBean(javax.sql.DataSource.class));
                factory.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
                factory.setManagedTypes(org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes.of(MyUser.class.getName()));
                factory.setJpaPropertyMap(java.util.Map.of("hibernate.hbm2ddl.auto", "create-drop"));
                return factory;
            });
            negative.getBeanDefinition("entityManagerFactory").setDependsOn("dataSource");
            assertThatThrownBy(negative::refresh).hasRootCauseInstanceOf(MySqlDataSourceGuard.UnsafeDataSourceException.class);
            assertThat(ormStarted.get()).as("Hibernate factory must never be initialized").isZero();
        }
        assertThat(ddlCounter("Com_create_table")).isEqualTo(creates);
        assertThat(ddlCounter("Com_drop_table")).isEqualTo(drops);
        assertSameFields(a, repository.findById((long) a.getId()).orElseThrow());
        assertSameFields(b, repository.findById((long) b.getId()).orElseThrow());
        System.out.println("MYSQL_IT_UNSAFE_DATASOURCE_REJECTED: attempt=" + attempt + ", Hibernate=NOT_INITIALIZED, DDL=0");
    }

    private long ddlCounter(String counter) {
        return Long.parseLong(jdbc.queryForMap("show global status like '" + counter + "'").get("Value").toString());
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> forbiddenHibernateSettings() {
        return MySqlHibernateBootstrapChecks.attempts();
    }

    @Test void realHibernateUrlBypassIsReproducedWithoutNetworkOrDdl() throws Exception {
        long creates = ddlCounter("Com_create_table"), drops = ddlCounter("Com_drop_table");
        MySqlHibernateBootstrapChecks.reproduceUrlPrecedenceWithoutNetworkOrDdl();
        assertThat(ddlCounter("Com_create_table")).isEqualTo(creates);
        assertThat(ddlCounter("Com_drop_table")).isEqualTo(drops);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @org.junit.jupiter.params.provider.MethodSource("forbiddenHibernateSettings")
    void alternativeHibernateConnectionsFailBeforeBootstrap(String route, String key) throws Exception {
        long creates = ddlCounter("Com_create_table"), drops = ddlCounter("Com_drop_table");
        MySqlHibernateBootstrapChecks.rejectsBeforeHibernate((MySqlDataSourceGuard) dataSource, route, key);
        assertThat(ddlCounter("Com_create_table")).as("no CREATE TABLE during refused bootstrap").isEqualTo(creates);
        assertThat(ddlCounter("Com_drop_table")).as("no DROP TABLE during refused bootstrap").isEqualTo(drops);
        assertSameFields(a, repository.findById((long) a.getId()).orElseThrow());
        assertSameFields(b, repository.findById((long) b.getId()).orElseThrow());
        System.out.println("MYSQL_IT_HIBERNATE_DDL_UNCHANGED: route=" + route + ", key=" + key + ", DDL=0");
    }
    @Test void deniedMutationRollsBackAllFields() {
        authenticate(a);
        assertThatThrownBy(() -> service.editUser(a.getId(), demotion("changed"))).isInstanceOf(AccessDeniedException.class);
        var stored = repository.findById((long) a.getId()).orElseThrow();
        assertThat(stored.getName()).isEqualTo("a"); assertThat(stored.getRoles()).isEqualTo("ROLE_SUPER_ADMIN");
    }
    @Test void databaseFailureRollsBackEarlierEntityChanges() {
        authenticate(a);
        UserEditRequest request = demotion("b");
        request.setRoles(Set.of("ROLE_ADMIN"));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            service.editUser(b.getId(), request);
            throw new IllegalStateException("synthetic failure after flush");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(repository.findById((long) b.getId()).orElseThrow().getRoles()).isEqualTo("ROLE_SUPER_ADMIN");
    }
    @Test void stalePersistenceContextCannotAuthorizeRevokedActor() throws Exception {
        authenticate(a);
        var pool = Executors.newSingleThreadExecutor();
        try {
            assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                em.find(MyUser.class, a.getId());
                try {
                    pool.submit(() -> { authenticate(b); try { service.editUser(a.getId(), demotion("a")); }
                        finally { SecurityContextHolder.clearContext(); } }).get(15, TimeUnit.SECONDS);
                } catch (Exception ex) { throw new AssertionError(ex); }
                service.deleteUser(b.getId());
            })).isInstanceOf(AccessDeniedException.class);
            assertThat(repository.findById((long) b.getId())).isPresent();
        } finally { pool.shutdownNow(); }
    }

    @Test void realDuplicateKeyConflictRollsBackFlushedRoleChange() {
        authenticate(a);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            service.editUser(b.getId(), demotion("b"));
            jdbc.update("insert into users (id, name, password, roles, account_instance_uuid) values (?, ?, ?, ?, UNHEX('00000000000040008000000000001000'))",
                    b.getId(), "duplicate", "synthetic-hash", "ROLE_USER");
        })).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .satisfies(error -> assertThat(sqlErrorCode(error)).isEqualTo(1062));
        assertThat(repository.findById((long) b.getId()).orElseThrow().getRoles()).isEqualTo("ROLE_SUPER_ADMIN");
        assertThat(repository.count()).isEqualTo(2);
    }

    @Test void lowerIdLockActuallyBlocksBeforeHigherIdIsRequested() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                em.find(MyUser.class, a.getId(), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                Future<Integer> blocked = pool.submit(() -> {
                    authenticate(b); // initiator has the higher ID; target has the lower ID.
                    try {
                        new TransactionTemplate(transactions).executeWithoutResult(workerStatus -> {
                            int previous = jdbc.queryForObject("select @@session.innodb_lock_wait_timeout", Integer.class);
                            try {
                                jdbc.execute("set session innodb_lock_wait_timeout=1");
                                service.deleteUser(a.getId());
                            } finally { jdbc.execute("set session innodb_lock_wait_timeout=" + previous); }
                        });
                        return 0;
                    } catch (org.springframework.dao.DataAccessException error) { return sqlErrorCode(error); }
                    finally { SecurityContextHolder.clearContext(); }
                });
                try { assertThat(blocked.get(10, TimeUnit.SECONDS)).isEqualTo(1205); }
                catch (Exception error) { throw new AssertionError("Expected a real InnoDB row-lock timeout", error); }
                org.mockito.Mockito.verify(repository).findForUpdate(a.getId());
                org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).findForUpdate(b.getId());
            });
            assertThat(repository.count()).isEqualTo(2);
        } finally { pool.shutdownNow(); }
    }

    private int sqlErrorCode(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql) return sql.getErrorCode();
        }
        return -1;
    }

    @Test void concurrentSameLoginUsesUniqueIndexAndDisplaysMvcErrorWithFullRollback() throws Exception {
        // Both real transactions have passed the optimistic name check before either UPDATE.
        saveBarrier.barrier = new CyclicBarrier(2);
        saveBarrier.connections.clear();
        saveBarrier.duplicateFailures.set(0);
        MyUser beforeA = TestAccounts.account(a.getId(), a.getName(), a.getRoles());
        beforeA.setPassword(a.getPassword());
        MyUser beforeB = TestAccounts.account(b.getId(), b.getName(), b.getRoles());
        beforeB.setPassword(b.getPassword());
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> submitSameLogin(a));
            var second = pool.submit(() -> submitSameLogin(b));
            var responseA = first.get(25, TimeUnit.SECONDS);
            var responseB = second.get(25, TimeUnit.SECONDS);
            assertThat(java.util.List.of(responseA.getResponse().getStatus(), responseB.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(302, 200);
            assertThat(saveBarrier.duplicateFailures.get()).as("one real MySQL UNIQUE violation, not just a pre-check").isEqualTo(1);
            assertThat(saveBarrier.connections).as("concurrent transactions use different MySQL connections").hasSize(2);
            MyUser loserBefore = responseA.getResponse().getStatus() == 200 ? beforeA : beforeB;
            var loserResponse = responseA.getResponse().getStatus() == 200 ? responseA : responseB;
            var winnerResponse = responseA.getResponse().getStatus() == 302 ? responseA : responseB;
            assertThat(winnerResponse.getResponse().getRedirectedUrl()).isEqualTo("/adminPanel");
            assertThat(loserResponse.getModelAndView().getViewName()).isEqualTo("adminPanel/user-editing");
            var errors = (org.springframework.validation.BindingResult) loserResponse.getModelAndView().getModel()
                    .get(org.springframework.validation.BindingResult.MODEL_KEY_PREFIX + "editForm");
            assertThat(errors.getFieldError("name").getDefaultMessage())
                    .isEqualTo("Пользователь с таким именем уже существует");
            assertThat(loserResponse.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                    .contains("Пользователь с таким именем уже существует");
            MyUser loser = repository.findById((long) loserBefore.getId()).orElseThrow();
            assertThat(loser.getId()).isEqualTo(loserBefore.getId());
            assertThat(loser.getName()).isEqualTo(loserBefore.getName());
            assertThat(loser.getRoles()).isEqualTo(loserBefore.getRoles());
            assertThat(loser.getPassword().equals(loserBefore.getPassword())).as("loser's password unchanged").isTrue();
            assertThat(repository.count()).isEqualTo(2);
            var winner = repository.findByName("shared-login").orElseThrow();
            assertThat(winner.getId()).isNotEqualTo(loser.getId());
            MyUser winnerBefore = loserBefore.getId() == beforeA.getId() ? beforeB : beforeA;
            assertThat(winner.getId()).isEqualTo(winnerBefore.getId());
            assertThat(winner.getPassword().equals(winnerBefore.getPassword())).as("winner's password unchanged").isTrue();
            assertThat(java.util.Arrays.asList(winner.getRoles().split(",")))
                    .containsExactlyInAnyOrder("ROLE_SUPER_ADMIN", "ROLE_ADMIN");
            System.out.println("MYSQL_IT_UNIQUE_RACE_OK: users_pk(name), SQL=1062/23000, connections=2, success=1, MVC error=1, full rollback");
        } finally {
            saveBarrier.barrier = null;
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).as("race workers terminate before the next test").isTrue();
        }
    }

    private org.springframework.test.web.servlet.MvcResult submitSameLogin(MyUser actor) throws Exception {
        try {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/saveEditUser")
                    .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(
                            new MyUserDetails(actor)))
                    .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                    .param("userID", String.valueOf(actor.getId())).param("name", "shared-login")
                    .param("roles", "ROLE_SUPER_ADMIN", "ROLE_ADMIN")).andReturn();
        } finally { SecurityContextHolder.clearContext(); }
    }
}
