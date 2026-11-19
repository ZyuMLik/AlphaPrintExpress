package com.zyumlik.springboot.alphaprintexpress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.PaperEditorActivation;
import com.zyumlik.springboot.alphaprintexpress.config.PaperWritePolicy;
import com.zyumlik.springboot.alphaprintexpress.controller.PaperWriteErrorHandler;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperDeleteController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository.SavedResponse;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperDeleteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.http.MediaType;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

class PaperWriteMySqlIT {
    private static final PaperFields ORIGINAL = new PaperFields("A-01", "Бумага", 300, 324, 487, 1);
    private static final PaperFields MOVED = new PaperFields("B-01", "Пластик", 200, 330, 480, 2);
    private static AnnotationConfigApplicationContext context;
    private static PaperWriteMySqlFixture mysql;
    private static PaperWriteService writer;
    private static PaperEditorService editor;
    private static PaperDeleteService deletes;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableMethodSecurity
    @EnableJpaRepositories(basePackageClasses = PaperRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = {PaperRepository.class, OfficeRepository.class, PaperLogsRepository.class}))
        @Import({PaperWriteService.class, PaperLogsServiceImpl.class, PaperEditorService.class, PaperDeleteService.class,
                PaperEditorActivation.class, PaperWritePolicy.class})
    static class Config {
        @Bean ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        }
        @Bean JdbcTemplate jdbcTemplate(DataSource dataSource) { return new JdbcTemplate(dataSource); }
        @Bean CoordinatedOperations paperOperations(JdbcTemplate jdbc) { return new CoordinatedOperations(jdbc); }

        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setManagedTypes(PersistenceManagedTypes.of(
                    Paper.class.getName(), Office.class.getName(), PaperLogs.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate",
                    "hibernate.dialect.storage_engine", "innodb", "hibernate.hbm2ddl.halt_on_error", true));
            return factory;
        }

        @Bean JpaTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }
    }

    /** Pauses one real request after all three writes, while its transaction is still open. */
    static class CoordinatedOperations extends PaperOperationRepository {
        private final ThreadLocal<Runnable> beforeReserve = new ThreadLocal<>();
        private final ThreadLocal<Runnable> afterComplete = new ThreadLocal<>();

        CoordinatedOperations(JdbcTemplate jdbc) {
            super(jdbc);
        }

        @Override
        public boolean reserve(int actor, UUID key, String kind, int format, byte[] hash) {
            Runnable action = beforeReserve.get();
            if (action != null) {
                action.run();
            }
            return super.reserve(actor, key, kind, format, hash);
        }

        <T> T beforeReservation(Runnable action, Supplier<T> request) {
            beforeReserve.set(action);
            try {
                return request.get();
            } finally {
                beforeReserve.remove();
            }
        }

        @Override
        public void complete(int actor, UUID key, int paperId, long journalId, SavedResponse response) {
            super.complete(actor, key, paperId, journalId, response);
            runAfterComplete();
        }

        @Override
        public void completeRejected(int actor, UUID key, int paperId, SavedResponse response) {
            super.completeRejected(actor, key, paperId, response);
            runAfterComplete();
        }

        private void runAfterComplete() {
            Runnable action = afterComplete.get();
            if (action != null) {
                action.run();
            }
        }

        <T> T duringCompletion(Runnable action, Supplier<T> request) {
            afterComplete.set(action);
            try {
                return request.get();
            } finally {
                afterComplete.remove();
            }
        }
    }

    @BeforeAll
    static void startDatabase() throws Exception {
        mysql = new PaperWriteMySqlFixture(Boolean.getBoolean("ape.paper.mysql.home-lab"));
        try (HikariDataSource migrationDataSource = mysql.dataSource()) {
            new ResourceDatabasePopulator(
                    new ClassPathResource("mysql-it/papers-legacy.sql"),
                    new FileSystemResource("db/migrations/papers/V1__add_paper_version.sql"),
                    new FileSystemResource("db/migrations/papers/V2__create_paper_write_requests.sql"),
                    new FileSystemResource("db/migrations/papers/V3__widen_paper_log_text.sql"))
                    .execute(migrationDataSource);
        }
        startContext();
        String version = jdbc.queryForObject("select version()", String.class);
        String expected = System.getProperty("ape.paper.mysql.expected-version");
        if (expected != null) {
            assertThat(version.split("-", 2)[0]).isEqualTo(expected);
        }
        System.out.println("Papers integration MySQL version: " + version);
        assertThat(jdbc.queryForList("select engine from information_schema.tables where table_schema=database()",
                String.class)).hasSize(4).containsOnly("InnoDB");
    }

    private static void startContext() {
        startContext("protected");
    }

    private static void startContext(String mode) {
        context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("paper-editor-test", Map.of(
                "ape.papers.write-mode", mode, "ape.papers.protected-editor.enabled", Boolean.toString(mode.equals("protected")),
                "ape.papers.protected-editor.legacy-writers-drained", Boolean.toString(mode.equals("protected")))));
        context.registerBean("dataSource", HikariDataSource.class, mysql::dataSource);
        context.register(Config.class);
        context.refresh();
        writer = context.getBean(PaperWriteService.class);
        editor = context.getBean(PaperEditorService.class);
        deletes = context.getBean(PaperDeleteService.class);
        jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        transaction = new TransactionTemplate(context.getBean(JpaTransactionManager.class));
        transaction.setTimeout(15);
    }

    @AfterAll
    static void stopDatabase() throws Exception {
        if (context != null) {
            context.close();
        }
        if (mysql != null) {
            mysql.close();
            assertThat(mysql.isClosed()).as("MySQL fixture is closed").isTrue();
        }
    }

    @BeforeEach
    void resetFixtures(TestInfo test) {
        boolean legacy = test.getTags().contains("legacy");
        if (context.getBean(PaperWritePolicy.class).protectedEnabled() == legacy) {
            context.close();
            startContext(legacy ? "legacy" : "protected");
        }
        jdbc.update("delete from paper_write_requests");
        jdbc.update("delete from paper_logs");
        jdbc.update("delete from papers");
        jdbc.update("delete from offices");
        jdbc.update("insert into offices (id, office) values (1, 'Крылова'), (2, 'Маркса')");
    }

    @Test
    void protectedDeleteIsAtomicAndIdempotent() {
        seed(20);
        UUID key = UUID.fromString("7138bc2a-4513-4b89-97ab-ab0001010203");
        SavedResponse first = delete(key, 0, 1);
        assertThat(first.status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from papers", Integer.class)).isZero();
        assertThat(journal()).hasSize(1);
        assertThat(operations()).isEqualTo(1);

        SavedResponse replay = delete(key, 0, 1);
        assertThat(replay.status()).isEqualTo(204);
        assertThat(journal()).hasSize(1);
        assertThat(operations()).isEqualTo(1);
    }

    @Test
    void staleDeleteVersionOrOfficeDoesNotChangeData() {
        seed(20);
        UUID versionKey = UUID.fromString("7238bc2a-4513-4b89-97ab-ab0001010204");
        assertThatThrownBy(() -> delete(versionKey, 1, 1))
                .isInstanceOf(PaperEditorException.class)
                .hasMessageContaining("изменились");
        assertThatThrownBy(() -> delete(UUID.randomUUID(), 0, 2))
                .isInstanceOf(PaperEditorException.class)
                .hasMessageContaining("Филиал");
        assertThat(jdbc.queryForObject("select count(*) from papers", Integer.class)).isEqualTo(1);
        assertThat(journal()).isEmpty();
        assertThat(operations()).isZero();
    }

    @Test
    void concurrentDeletesProduceOneJournalAndOneCommittedReceipt() throws Exception {
        seed(20);
        UUID winner = UUID.fromString("a138bc2a-4513-4b89-97ab-ab0001010205");
        UUID loser = UUID.fromString("b238bc2a-4513-4b89-97ab-ab0001010206");
        var staged = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var blocker = new AtomicLong();
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> context.getBean(CoordinatedOperations.class).duringCompletion(() -> {
                blocker.set(connectionId());
                staged.countDown();
                await(release);
            }, () -> delete(winner, 0, 1)));
            await(staged);
            var second = workers.submit(() -> delete(loser, 0, 1));
            awaitPrimaryWait("papers", null, blocker.get(), 1);
            assertThat(stock()).isEqualTo(20);
            assertThat(journal()).isEmpty();
            assertThat(operations()).isZero();

            release.countDown();
            assertThat(first.get(8, TimeUnit.SECONDS).status()).isEqualTo(204);
            assertThatThrownBy(() -> second.get(8, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PaperWriteException.class)
                    .cause().isInstanceOfSatisfying(PaperWriteException.class,
                            error -> assertThat(error.reason()).isEqualTo(PaperWriteException.Reason.NOT_FOUND));
            assertThat(jdbc.queryForObject("select count(*) from papers", Integer.class)).isZero();
            assertThat(delete(winner, 0, 1).status()).isEqualTo(204);
            assertThat(journal()).hasSize(1);
            assertThat(jdbc.queryForList("""
                    select lower(hex(operation_key)) from paper_write_requests
                    where operation_kind='DELETE' and response_status=204 and completed_at is not null
                    """, String.class)).containsExactly(winner.toString().replace("-", ""));
            assertThat(operations()).isEqualTo(1);
        } finally {
            release.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest(name = "{0} with deltas {1} and {2}")
    @CsvSource({"20, 5, 7, 25, 32, false", "19, -9, -10, 10, 0, false", "5, -4, -4, 1, 1, true"})
    @Tag("legacy")
    void concurrentDeltasUseTheLatestCommittedStock(int initial, int firstDelta, int secondDelta,
                                                      int intermediate, int expected, boolean secondRejected) throws Exception {
        seed(initial);
        var firstFlushed = new CountDownLatch(1);
        var secondReady = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var blocker = new AtomicLong();
        var waiter = new AtomicLong();
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> admin(() -> transaction.execute(status -> {
                blocker.set(connectionId());
                var result = writer.update(1, ORIGINAL, firstDelta);
                firstFlushed.countDown();
                await(releaseFirst);
                return result;
            })));
            await(firstFlushed);
            var second = workers.submit(() -> admin(() -> transaction.execute(status -> {
                waiter.set(connectionId());
                secondReady.countDown();
                return writer.update(1, ORIGINAL, secondDelta);
            })));
            await(secondReady);
            assertThat(waiter.get()).isNotEqualTo(blocker.get());
            awaitRecordLock(waiter.get(), blocker.get());
            assertThat(second.isDone()).isFalse();
            releaseFirst.countDown();

            assertThat(first.get(10, TimeUnit.SECONDS).sheets()).isEqualTo(intermediate);
            if (secondRejected) {
                assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .cause().isInstanceOfSatisfying(PaperWriteException.class,
                                ex -> assertThat(ex.reason()).isEqualTo(PaperWriteException.Reason.NEGATIVE_STOCK));
            } else {
                assertThat(second.get(10, TimeUnit.SECONDS).sheets()).isEqualTo(expected);
            }
            assertThat(stock()).isEqualTo(expected);
            assertThat(journal()).containsExactlyElementsOf(secondRejected
                    ? List.of(log(initial, intermediate))
                    : List.of(log(initial, intermediate), log(intermediate, expected)));
        } finally {
            releaseFirst.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource({"-1, 0, -1", "-7, 0, -7", "0, 0, 0", "19, 1, 20", "20, -20, 0",
            "2147483646, 1, 2147483647", "2147483647, -2147483647, 0"})
    @Tag("legacy")
    void acceptsBoundariesAndLogsActualValues(int initial, int delta, int expected) {
        seed(initial);
        var result = admin(() -> writer.update(1, MOVED, delta));
        assertThat(result.sheets()).isEqualTo(expected);
        assertThat(result.officePaper().office()).isEqualTo("Маркса");
        assertThat(stock()).isEqualTo(expected);
        assertThat(jdbc.queryForObject("select office_id from papers where id=1", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select office_id from paper_logs", Integer.class)).isEqualTo(2);
        assertThat(journal()).containsExactly(List.of(
                "A-01,<br>Бумага,<br>300 г/м2, 324х487 мм, " + quantity(initial),
                "B-01,<br>Пластик,<br>200 мкн, 330х480 мм, " + quantity(expected)));
        assertThat(jdbc.queryForObject("select paper_correction from paper_logs", String.class))
                .contains("Крылова -> Маркса");
    }

    @ParameterizedTest
    @CsvSource({"-1, 1, UNTRACKED_STOCK", "-7, -1, UNTRACKED_STOCK", "0, -1, NEGATIVE_STOCK",
            "20, -2147483648, NEGATIVE_STOCK", "2147483647, 1, STOCK_OVERFLOW"})
    @Tag("legacy")
    void rejectsIllegalDeltasWithoutChangingAnyFields(int initial, int delta, PaperWriteException.Reason reason) {
        seed(initial);
        var before = paperState();
        assertThatThrownBy(() -> admin(() -> writer.update(1, MOVED, delta)))
                .isInstanceOfSatisfying(PaperWriteException.class, ex -> assertThat(ex.reason()).isEqualTo(reason));
        assertThat(paperState()).isEqualTo(before);
        assertThat(journal()).isEmpty();
    }

    @Test
    @Tag("legacy")
    void lockTimeoutRollsBackTheWaitingChange() {
        seed(20);
        var worker = Executors.newSingleThreadExecutor();
        try {
            admin(() -> transaction.execute(status -> {
                var first = writer.update(1, ORIGINAL, 5);
                var blocked = worker.submit(() -> admin(() -> transaction.execute(waiting -> {
                    jdbc.execute("set session innodb_lock_wait_timeout=1");
                    try {
                        return writer.update(1, ORIGINAL, 7);
                    } finally {
                        jdbc.execute("set session innodb_lock_wait_timeout=default");
                    }
                })));
                assertThatThrownBy(() -> blocked.get(8, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(DataAccessException.class)
                        .rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                                ex -> assertThat(ex.getErrorCode()).isEqualTo(1205));
                return first;
            }));
        } finally {
            worker.shutdownNow();
        }
        assertThat(stock()).isEqualTo(25);
        assertThat(journal()).containsExactly(log(20, 25));
    }

    @Test
    @Tag("legacy")
    void aLockedPaperDoesNotLockAnotherPaperInTheSameOffice() {
        seed(20);
        seed(2, 10);
        var worker = Executors.newSingleThreadExecutor();
        try {
            admin(() -> transaction.execute(status -> {
                var first = writer.update(1, ORIGINAL, 5);
                var other = worker.submit(() -> admin(() -> writer.update(2, ORIGINAL, 2)));
                try {
                    assertThat(other.get(4, TimeUnit.SECONDS).sheets()).isEqualTo(12);
                } catch (Exception ex) {
                    throw new AssertionError("A different paper could not be updated during the lock", ex);
                }
                return first;
            }));
        } finally {
            worker.shutdownNow();
        }
        assertThat(stock()).isEqualTo(25);
        assertThat(journal()).containsExactly(log(20, 25), log(10, 12));
    }

    @Test
    @Tag("legacy")
    void journalInsertFailureRollsBackCreationMoveAndDeletion() {
        seed(20);
        var before = paperState();
        jdbc.execute("""
                create trigger fail_paper_journal before insert on paper_logs for each row
                signal sqlstate '45000' set message_text = 'forced test journal failure'
                """);
        try {
            assertThatThrownBy(() -> admin(() -> writer.create(MOVED, 5, 3)))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> admin(() -> writer.update(1, MOVED, 5)))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> superAdmin(() -> writer.delete(1))).isInstanceOf(DataAccessException.class);
            assertThat(paperState()).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from papers", Integer.class)).isEqualTo(1);
            assertThat(journal()).isEmpty();
        } finally {
            jdbc.execute("drop trigger fail_paper_journal");
        }
        assertThat(admin(() -> writer.update(1, MOVED, 5)).sheets()).isEqualTo(25);
    }

    @Test
    @Tag("legacy")
    void createAndDeleteRecordFinalStockAndPreserveRoleSeparation() {
        PaperWriteResult result = admin(() -> writer.create(MOVED, 19, 1));
        assertThatThrownBy(() -> admin(() -> { writer.delete(result.id()); return null; }))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> superAdmin(() -> writer.update(result.id(), MOVED, 1)))
                .isInstanceOf(AccessDeniedException.class);
        superAdmin(() -> writer.delete(result.id()));
        assertThat(journal()).containsExactly(
                List.of("Добавление", "B-01,<br>Пластик,<br>200 мкн, 330х480 мм, 20л."),
                List.of("B-01,<br>Пластик,<br>200 мкн, 330х480 мм, 20л.", "Удаление"));
        assertThat(jdbc.queryForObject("select count(*) from papers", Integer.class)).isZero();
    }

    @Test
    @Tag("legacy")
    void cleanupFailureAfterCommitDoesNotUndoOrRepeatTheChange() {
        seed(20);
        for (int index = 0; index < 100; index++) {
            jdbc.update("insert into paper_logs (paper_old, paper_update) values ('old','old')");
        }
        jdbc.execute("""
                create trigger fail_paper_cleanup before delete on paper_logs for each row
                signal sqlstate '45000' set message_text = 'forced test cleanup failure'
                """);
        try {
            assertThat(admin(() -> writer.update(1, ORIGINAL, 5)).sheets()).isEqualTo(25);
            assertThat(stock()).isEqualTo(25);
            assertThat(journal()).hasSize(101).last().isEqualTo(log(20, 25));
        } finally {
            jdbc.execute("drop trigger fail_paper_cleanup");
        }
        assertThat(admin(() -> writer.update(1, ORIGINAL, 2)).sheets()).isEqualTo(27);
        assertThat(journal()).hasSize(101).last().isEqualTo(log(25, 27));
    }

    @Test
    void stockPutReplaysIdenticalRequestAndRejectsChangedDelta() throws IOException {
        seed(20);
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var original = editorCall(mvc, editorRequest(key));
        assertCommitted(key, original);
        var committedPaper = paperState();

        var replay = editorCall(mvc, editorRequest(key));
        assertSameResponse(original, replay);
        assertCommitted(key, replay);

        assertKeyConflict(editorCall(mvc, stockRequest(key, 0, -5)));
        assertThat(paperState()).isEqualTo(committedPaper);
        assertThat(journal()).containsExactly(log(20, 16));
        assertCommitted(key, original);
    }

    @Test
    void sequentialReplayReturnsTheOriginalBytesAfterAnIndependentChange() {
        seed(20);
        UUID key = UUID.randomUUID();
        var first = edit(key, stockCommand(0, -4));
        edit(UUID.randomUUID(), stockCommand(0, -2));

        assertThat(edit(key, stockCommand(0, -4)).body()).isEqualTo(first.body());
        assertThatThrownBy(() -> edit(key, stockCommand(0, -3)))
                .isInstanceOfSatisfying(PaperEditorException.class, error ->
                        assertThat(error.code()).isEqualTo(PaperEditorException.Code.IDEMPOTENCY_KEY_REUSED));
        assertThat(stock()).isEqualTo(14);
        assertThat(journal()).containsExactly(log(20, 16), log(16, 14));
        assertThat(operations()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"20,200,16,1", "2,422,2,0"})
    void lostResponseIsRecoveredAfterRestartingTheSpringContext(int initial, int statusCode, int finalStock,
                                                                 int journalCount) throws IOException {
        seed(initial);
        UUID key = UUID.randomUUID();
        var droppedResponse = MockMvcBuilders.standaloneSetup(new PaperEditorController(editor))
                .addFilters((request, response, chain) -> {
                    chain.doFilter(request, response);
                    throw new IOException("test connection closed after dispatch");
                }).build();
        admin(() -> {
            assertThatThrownBy(() -> droppedResponse.perform(editorRequest(key)))
                    .isInstanceOf(IOException.class).hasMessage("test connection closed after dispatch");
            return null;
        });
        var committed = receipt(7, key);
        context.close();
        startContext();

        var replay = editorCall(editorMvc(), editorRequest(key));
        assertThat(replay.getResponse().getStatus()).isEqualTo(statusCode);
        assertThat(replay.getResponse().getContentType()).isEqualTo(committed.get("response_type"));
        assertThat(replay.getResponse().getContentAsByteArray()).isEqualTo((byte[]) committed.get("response_body"));
        if (statusCode == 422) {
            assertRejectedReceipt(committed, replay, "NEGATIVE_STOCK");
        } else {
            assertThat(journal()).containsExactly(log(20, 16));
        }
        assertThat(stock()).isEqualTo(finalStock);
        assertThat(journal()).hasSize(journalCount);
        assertThat(operations()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"20,200,16,1", "2,422,2,0"})
    void identicalConcurrentPutWaitsForTheOriginalReceipt(int initial, int statusCode, int finalStock,
                                                           int journalCount) throws Exception {
        seed(initial);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var workers = Executors.newFixedThreadPool(2);
        var staged = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var firstConnection = new AtomicLong();
        try {
            var first = workers.submit(() -> context.getBean(CoordinatedOperations.class).duringCompletion(() -> {
                firstConnection.set(connectionId());
                staged.countDown();
                await(release);
            }, () -> editorCall(mvc, editorRequest(key))));
            await(staged);
            var second = workers.submit(() -> editorCall(mvc, editorRequest(key)));
            awaitPrimaryWait("paper_write_requests", null, firstConnection.get(), 1);
            assertUnchanged(before);
            release.countDown();
            var original = first.get(8, TimeUnit.SECONDS);
            assertThat(original.getResponse().getStatus()).isEqualTo(statusCode);
            assertSameResponse(original, second.get(8, TimeUnit.SECONDS));
            if (statusCode == 200) {
                assertCommitted(key, original);
                assertThat(journal()).containsExactly(log(20, 16));
            } else {
                assertRejectedReceipt(receipt(7, key), original, "NEGATIVE_STOCK");
            }
            assertThat(stock()).isEqualTo(finalStock);
            assertThat(jdbc.queryForObject("select version from papers where id=1", Long.class)).isEqualTo(journalCount);
            assertThat(journal()).hasSize(journalCount);
            assertThat(operations()).isEqualTo(1);
        } finally {
            release.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource({"20,200", "2,422"})
    void differentPayloadAndDeleteCannotReusePutKey(int initial, int statusCode) throws Exception {
        seed(initial);
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var original = editorCall(mvc, editorRequest(key));
        assertThat(original.getResponse().getStatus()).isEqualTo(statusCode);
        var before = paperState();
        var logs = journal();
        assertKeyConflict(editorCall(mvc, stockRequest(key, 0, -1)));

        var deleteMvc = MockMvcBuilders.standaloneSetup(new PaperDeleteController(deletes))
                .setControllerAdvice(new PaperWriteErrorHandler()).build();
        var crossKind = withAuthority(7, "ROLE_SUPER_ADMIN", () -> perform(deleteMvc,
                MockMvcRequestBuilders.delete("/api/papers-v2/1").header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":\"0\",\"expectedOfficeId\":1}")));
        assertKeyConflict(crossKind);
        assertSameResponse(original, editorCall(mvc, editorRequest(key)));
        assertThat(operations()).isEqualTo(1);
        assertThat(paperState()).isEqualTo(before);
        assertThat(journal()).isEqualTo(logs);
    }

    private static void assertKeyConflict(MvcResult result) throws IOException {
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        var problem = mapper().readTree(result.getResponse().getContentAsByteArray());
        assertThat(problem.path("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(problem.has("receiptFinalized")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"NOT_FOUND,404", "UNKNOWN_OFFICE,422", "STOCK_OVERFLOW,422"})
    void remainingBusinessRejectionsAreFinalizedWithoutWrites(String code, int statusCode) throws IOException {
        UUID key = UUID.randomUUID();
        if (!code.equals("NOT_FOUND")) {
            seed(Integer.MAX_VALUE);
        }
        var before = paperState();
        MockMvc mvc = editorMvc();
        Supplier<MockHttpServletRequestBuilder> request = switch (code) {
            case "NOT_FOUND" -> () -> editorRequest(key);
            case "STOCK_OVERFLOW" -> () -> stockRequest(key, 0, 1);
            case "UNKNOWN_OFFICE" -> () -> put("/api/papers-v2/1").header("Idempotency-Key", key.toString())
                    .contentType(MediaType.APPLICATION_JSON).content("""
                            {"expectedVersion":"0","delta":0,"metadata":{"cell":"A-01","name":"Synthetic",
                             "density":300,"width":324,"height":487,"officeId":3}}
                            """);
            default -> throw new AssertionError("Unexpected test code: " + code);
        };
        var original = editorCall(mvc, request.get());
        assertThat(original.getResponse().getStatus()).isEqualTo(statusCode);
        assertRejectedReceipt(receipt(7, key), original, code);
        assertSameResponse(original, editorCall(mvc, request.get()));
        assertThat(paperState()).isEqualTo(before);
        assertThat(journal()).isEmpty();
        assertThat(operations()).isEqualTo(1);
    }

    @Test
    void connectionLossBeforeCommitRollsBackTheStagedWrites() throws Exception {
        seed(20);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var staged = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var connection = new AtomicLong();
        var worker = Executors.newSingleThreadExecutor();
        try {
            var interrupted = worker.submit(() -> context.getBean(CoordinatedOperations.class).duringCompletion(() -> {
                connection.set(connectionId());
                staged.countDown();
                await(release);
            }, () -> editorCall(mvc, editorRequest(key))));
            await(staged);
            assertUnchanged(before);
            jdbc.execute("KILL CONNECTION " + connection.get());
            release.countDown();
            var failed = interrupted.get(8, TimeUnit.SECONDS);
            assertThat(failed.getResponse().getStatus()).isEqualTo(503);
            assertThat(mapper().readTree(failed.getResponse().getContentAsByteArray()).has("receiptFinalized")).isFalse();
            assertUnchanged(before);
            context.close();
            startContext();
            var retry = editorCall(editorMvc(), editorRequest(key));
            assertCommitted(key, retry);
            assertReplay(editorMvc(), key, retry);
        } finally {
            release.countDown();
            worker.shutdownNow();
            assertThat(worker.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void failingToSaveARejectionRollsBackItsReservation() throws Exception {
        seed(2);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        jdbc.execute("""
                CREATE TRIGGER fail_rejected_receipt BEFORE UPDATE ON paper_write_requests
                FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced rejection receipt failure'
                """);
        try {
            var failed = editorCall(mvc, editorRequest(key));
            assertSqlError(failed, 1644);
            assertThat(failed.getResponse().getStatus()).isEqualTo(503);
            assertThat(mapper().readTree(failed.getResponse().getContentAsByteArray()).has("receiptFinalized")).isFalse();
            assertUnchanged(before);
        } finally {
            jdbc.execute("DROP TRIGGER fail_rejected_receipt");
        }
        var rejected = editorCall(mvc, editorRequest(key));
        assertThat(rejected.getResponse().getStatus()).isEqualTo(422);
        assertRejectedReceipt(receipt(7, key), rejected, "NEGATIVE_STOCK");
        assertThat(paperState()).isEqualTo(before);
        assertThat(journal()).isEmpty();
    }

    private static MockHttpServletRequestBuilder editorRequest(UUID key) {
        return stockRequest(key, 0, -4);
    }

    private static MockHttpServletRequestBuilder stockRequest(UUID key, long version, int delta) {
        return put("/api/papers-v2/1").header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":\"%d\",\"delta\":%d,\"expectedOfficeId\":1}".formatted(version, delta));
    }

    @Test
    void lateOriginalCannotApplyAfterItsReplayWasRejected() throws Exception {
        seed(4);
        UUID rejectedKey = UUID.randomUUID();
        UUID correctedKey = UUID.randomUUID();
        UUID replenishmentKey = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var workers = Executors.newSingleThreadExecutor();
        var beforeReserve = new CountDownLatch(1);
        var releaseOriginal = new CountDownLatch(1);
        try {
            var delayed = workers.submit(() -> context.getBean(CoordinatedOperations.class).beforeReservation(() -> {
                beforeReserve.countDown();
                await(releaseOriginal);
            }, () -> editorCall(mvc, stockRequest(rejectedKey, 0, -8))));
            await(beforeReserve);
            var rejected = editorCall(mvc, stockRequest(rejectedKey, 0, -8));
            assertThat(rejected.getResponse().getStatus()).isEqualTo(422);
            assertThat(stock()).isEqualTo(4);
            assertThat(jdbc.queryForObject("select version from papers where id=1", Long.class)).isZero();
            assertThat(journal()).isEmpty();
            var receiptBeforeRelease = receipt(7, rejectedKey);
            if (!receiptBeforeRelease.isEmpty()) {
                assertRejectedReceipt(receiptBeforeRelease, rejected, "NEGATIVE_STOCK");
            }
            var corrected = editorCall(mvc, stockRequest(correctedKey, 0, -2));
            assertThat(corrected.getResponse().getStatus()).isEqualTo(200);
            var replenishment = withAuthority(8, "ROLE_ADMIN",
                    () -> editor.update(1, replenishmentKey, stockCommand(1, 10), "/api/papers-v2/1"));
            assertThat(replenishment.status()).isEqualTo(200);
            releaseOriginal.countDown();
            var replay = delayed.get(8, TimeUnit.SECONDS);
            assertThat(stock()).as("stock after delayed original (HTTP %s)", replay.getResponse().getStatus())
                    .isEqualTo(12);
            assertThat(jdbc.queryForObject("select version from papers where id=1", Long.class)).isEqualTo(2);
            assertThat(journal()).containsExactly(log(4, 2), log(2, 12));
            assertThat(operations()).isEqualTo(3);
            assertSameResponse(rejected, replay);
            assertRejectedReceipt(receiptBeforeRelease, rejected, "NEGATIVE_STOCK");
            assertRejectedReceipt(receipt(7, rejectedKey), rejected, "NEGATIVE_STOCK");
            assertThat(receipt(7, rejectedKey).get("completed_at")).isEqualTo(receiptBeforeRelease.get("completed_at"));
            var correctedReceipt = receipt(7, correctedKey);
            var replenishmentReceipt = receipt(8, replenishmentKey);
            assertThat(receiptBeforeRelease).containsEntry("fingerprint",
                    "C4985D0CAE12C46380F2E210892DC3D7083B4AB7CE3B211B1790F481253C2A66");
            assertThat(correctedReceipt).containsEntry("response_status", 200)
                    .containsEntry("response_type", corrected.getResponse().getContentType())
                    .containsEntry("fingerprint", "839D5201F4074C42E5441406A314C86B27827DA17A8F397A0A8E1AE678ED128E");
            assertThat((byte[]) correctedReceipt.get("response_body")).isEqualTo(corrected.getResponse().getContentAsByteArray());
            assertThat(replenishmentReceipt).containsEntry("response_status", 200)
                    .containsEntry("response_type", replenishment.contentType())
                    .containsEntry("fingerprint", "1882005BAFF83C1DCED8EE8F6C22E0190694D3ECDF26E306C9B23335F47D6427");
            assertThat((byte[]) replenishmentReceipt.get("response_body")).isEqualTo(replenishment.body());
            System.out.println("Race A SQL: sheets=12 version=2 journal=2 receipts=3 K=422/null L=200 replenishment=200");
        } finally {
            releaseOriginal.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static Map<String, Object> receipt(int actor, UUID key) {
        return jdbc.queryForList("""
                select paper_id, journal_id, response_status, response_type, response_body,
                       completed_at, hex(request_hash) as fingerprint
                from paper_write_requests where actor_id=? and operation_key=unhex(?)
                """, actor, key.toString().replace("-", "")).stream().findFirst().orElseGet(Map::of);
    }

    private static void assertRejectedReceipt(Map<String, Object> receipt, MvcResult result, String code)
            throws IOException {
        var response = result.getResponse();
        assertThat(receipt).containsEntry("paper_id", 1).containsEntry("journal_id", null)
                .containsEntry("response_status", response.getStatus())
                .containsEntry("response_type", MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(receipt.get("completed_at")).isNotNull();
        assertThat((String) receipt.get("fingerprint")).matches("[A-F0-9]{64}");
        assertThat((byte[]) receipt.get("response_body")).isEqualTo(response.getContentAsByteArray());
        var problem = mapper().readTree(response.getContentAsByteArray());
        assertThat(problem.path("code").asText()).isEqualTo(code);
        assertThat(problem.path("receiptFinalized").booleanValue()).isTrue();
    }

    private static void assertSameResponse(MvcResult original, MvcResult replay) {
        assertThat(replay.getResponse().getStatus()).isEqualTo(original.getResponse().getStatus());
        assertThat(replay.getResponse().getContentType()).isEqualTo(original.getResponse().getContentType());
        assertThat(replay.getResponse().getContentAsByteArray()).isEqualTo(original.getResponse().getContentAsByteArray());
    }

    @Test
    void aKeyFromAnotherAuthorizedAccountDoesNotReplayItsResult() {
        seed(20);
        UUID key = UUID.randomUUID();
        var first = edit(key, stockCommand(0, -4));
        var second = withAuthority(8, "ROLE_ADMIN", () -> editor.update(1, key, stockCommand(0, -4), "/api/papers-v2/1"));
        assertThat(second.body()).isNotEqualTo(first.body());
        assertThat(stock()).isEqualTo(12);
        assertThat(jdbc.queryForList("select actor_id from paper_write_requests order by actor_id", Integer.class))
                .containsExactly(7, 8);
        assertThat(journal()).containsExactly(log(20, 16), log(16, 12));
    }

    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false"})
    void realConcurrentRequestsWaitForTheSameKeyOrPaper(boolean sameKey, boolean differentPayload) throws Exception {
        seed(20);
        UUID firstKey = UUID.randomUUID();
        UUID secondKey = sameKey ? firstKey : UUID.randomUUID();
        var workers = Executors.newFixedThreadPool(2);
        try (var blocker = context.getBean(DataSource.class).getConnection()) {
            blocker.setAutoCommit(false);
            try (var statement = blocker.createStatement();
                 var result = statement.executeQuery("SELECT id FROM papers WHERE id = 1 FOR UPDATE")) {
                assertThat(result.next()).isTrue();
            }
            try {
                var first = workers.submit(() -> edit(firstKey, stockCommand(0, -4)));
                awaitPrimaryWait("papers", null, null, 1);
                var second = workers.submit(() -> edit(secondKey, stockCommand(0, differentPayload ? -5 : -4)));
                awaitPrimaryWait(sameKey ? "paper_write_requests" : "papers", null, null, sameKey ? 1 : 2);
                assertThat(second.isDone()).isFalse();
                blocker.commit();

                var result = first.get(10, TimeUnit.SECONDS);
                if (differentPayload) {
                    assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).cause()
                            .isInstanceOfSatisfying(PaperEditorException.class, error ->
                                    assertThat(error.code()).isEqualTo(PaperEditorException.Code.IDEMPOTENCY_KEY_REUSED));
                } else if (sameKey) {
                    assertThat(second.get(10, TimeUnit.SECONDS).body()).isEqualTo(result.body());
                } else {
                    assertThat(second.get(10, TimeUnit.SECONDS).status()).isEqualTo(200);
                }
            } finally {
                blocker.rollback();
            }
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(stock()).isEqualTo(sameKey ? 16 : 12);
        assertThat(journal()).containsExactlyElementsOf(sameKey ? List.of(log(20, 16))
                : List.of(log(20, 16), log(16, 12)));
        assertThat(operations()).isEqualTo(sameKey ? 1 : 2);
    }

    @Test
    void staleMetadataIsRejectedButIndependentStockCommandPreservesNewFields() throws IOException {
        seed(20);
        var metadata = new PaperFields("A-02", "Проверенное имя", 300, 324, 487, 1);
        edit(UUID.randomUUID(), new PaperEditorService.Command(0, 0, null, metadata));
        var rejection = edit(UUID.randomUUID(), new PaperEditorService.Command(0, -2, null, ORIGINAL));
        assertThat(rejection.status()).isEqualTo(409);
        var problem = mapper().readTree(rejection.body());
        assertThat(problem.path("code").asText()).isEqualTo("PAPER_VERSION_CONFLICT");
        assertThat(problem.path("currentVersion").asText()).isEqualTo("1");
        assertThat(stock()).isEqualTo(20);
        assertThat(operations()).isEqualTo(2);
        edit(UUID.randomUUID(), stockCommand(0, -2));
        var current = admin(() -> editor.get(1));
        assertThat(current.version()).isEqualTo("2");
        assertThat(current.paper().name()).isEqualTo("Проверенное имя");
        assertThat(current.paper().cell()).isEqualTo("A-02");
        assertThat(current.paper().sheets()).isEqualTo(18);
        assertThat(journal()).hasSize(2);
    }

    @Test
    @Tag("legacy")
    void legacyUpdateBumpsVersionAndStockCommandRejectsAnOfficeMove() throws IOException {
        seed(20);
        assertThat(admin(() -> writer.update(1, MOVED, -2)).sheets()).isEqualTo(18);
        context.close();
        startContext(); // No legacy/protected overlap: retain the committed row across the cutover.
        assertThat(admin(() -> editor.get(1)).version()).isEqualTo("1");
        var rejection = edit(UUID.randomUUID(), stockCommand(0, -2));
        assertThat(rejection.status()).isEqualTo(409);
        assertThat(mapper().readTree(rejection.body()).path("code").asText()).isEqualTo("PAPER_OFFICE_CONFLICT");
        assertThat(stock()).isEqualTo(18);
        assertThat(operations()).isEqualTo(1);
        assertThat(journal()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"paper_logs,INSERT", "paper_write_requests,UPDATE"})
    void rollsBackReservationPaperVersionAndJournalWhenPersistenceFails(String table, String event) {
        seed(20);
        UUID key = UUID.randomUUID();
        var before = paperState();
        jdbc.execute("CREATE TRIGGER fail_editor_write BEFORE " + event + " ON " + table
                + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced editor test failure'");
        try {
            assertThatThrownBy(() -> edit(key, stockCommand(0, -4))).isInstanceOf(DataAccessException.class);
            assertThat(paperState()).isEqualTo(before);
            assertThat(journal()).isEmpty();
            assertThat(operations()).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER fail_editor_write");
        }
        assertThat(edit(key, stockCommand(0, -4)).status()).isEqualTo(200);
        assertThat(stock()).isEqualTo(16);
        assertThat(journal()).hasSize(1);
        assertThat(operations()).isEqualTo(1);
    }

    @Test
    void receiptRemainsAvailableAfterJournalAndPaperAreDeleted() {
        seed(20);
        UUID key = UUID.randomUUID();
        var original = edit(key, stockCommand(0, -4));
        jdbc.update("delete from paper_logs");
        assertThat(delete(UUID.randomUUID(), 1, 1).status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from papers", Integer.class)).isZero();
        assertThat(edit(key, stockCommand(0, -4)).body()).isEqualTo(original.body());
        assertThat(journal()).hasSize(1);
        assertThat(operations()).isEqualTo(2);
    }

    @Test
    void protectedCommandPreservesUntrackedStockAndRejectsNonZeroDelta() throws IOException {
        seed(-7);
        var rejection = edit(UUID.randomUUID(), stockCommand(0, 1));
        assertThat(rejection.status()).isEqualTo(422);
        assertThat(mapper().readTree(rejection.body()).path("code").asText()).isEqualTo("UNTRACKED_STOCK");
        assertThat(journal()).isEmpty();
        assertThat(operations()).isEqualTo(1);
        edit(UUID.randomUUID(), new PaperEditorService.Command(0, 0, null, MOVED));
        assertThat(stock()).isEqualTo(-7);
        assertThat(journal()).hasSize(1);
    }

    @Test
    void maximumMetadataIsWrittenToAllThreeJournalColumnsAndReplayedWithoutTruncation() throws Exception {
        seed(20);
        String oldCell = "Ж".repeat(255);
        String oldName = "Я".repeat(255);
        String newCell = "📄".repeat(127) + "Я";
        String newName = "紙".repeat(255);
        String oldOffice = "К".repeat(255);
        String newOffice = "М".repeat(255);
        jdbc.update("update papers set cell=?, name=? where id=1", oldCell, oldName);
        jdbc.update("update offices set office=? where id=1", oldOffice);
        jdbc.update("update offices set office=? where id=2", newOffice);
        var metadata = new PaperFields(newCell, newName, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, 2);
        String body = mapper().writeValueAsString(Map.of("expectedVersion", "0", "delta", -4, "metadata", metadata));
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var first = editorCall(mvc, editorRequest(key).content(body));
        var replay = editorCall(mvc, editorRequest(key).content(body));
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat(replay.getResponse().getContentAsByteArray()).isEqualTo(first.getResponse().getContentAsByteArray());

        String max = Integer.toString(Integer.MAX_VALUE);
        assertThat(journal()).containsExactly(List.of(
                oldCell + ",<br>" + oldName + ",<br>300 г/м2, 324х487 мм, 20л.",
                newCell + ",<br>" + newName + ",<br>" + max + " г/м2, " + max + "х" + max + " мм, 16л."));
        assertThat(jdbc.queryForObject("select paper_correction from paper_logs", String.class)).isEqualTo(
                oldCell + " -> " + newCell + "<br>" + oldOffice + " -> " + newOffice + "<br>"
                        + oldName + " -><br>" + newName + "<br>300 -> " + max + " г/м2 (мкн)<br>324x487 -> "
                        + max + "x" + max + "<br>-4 л");
        assertCommitted(key, first);
        var paper = mapper().readTree(first.getResponse().getContentAsByteArray()).path("paper");
        assertThat(paper.path("cell").asText()).isEqualTo(newCell);
        assertThat(paper.path("name").asText()).isEqualTo(newName);
    }

    @Test
    void waitingRequestTakesOverTheSameKeyAfterTheFirstRequestRollsBack() throws Exception {
        seed(20);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var workers = Executors.newFixedThreadPool(2);
        var firstStaged = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var firstConnection = new AtomicLong();
        try {
            var first = workers.submit(() -> context.getBean(CoordinatedOperations.class).duringCompletion(() -> {
                firstConnection.set(connectionId());
                firstStaged.countDown();
                await(releaseFirst);
                jdbc.execute("SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced rollback of first reservation'");
            }, () -> editorCall(mvc, editorRequest(key))));
            await(firstStaged);
            var second = workers.submit(() -> editorCall(mvc, editorRequest(key)));
            awaitPrimaryWait("paper_write_requests", null, firstConnection.get(), 1);
            assertUnchanged(before);
            releaseFirst.countDown();
            assertSqlError(first.get(8, TimeUnit.SECONDS), 1644);
            var success = second.get(8, TimeUnit.SECONDS);
            assertCommitted(key, success);
            assertThat(journal()).containsExactly(log(20, 16));
            assertReplay(mvc, key, success);
        } finally {
            releaseFirst.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void lockTimeoutAfterReservationRollsBackAndSameKeyCanBeRetried() throws Exception {
        seed(20);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var worker = Executors.newSingleThreadExecutor();
        try (var blocker = context.getBean(DataSource.class).getConnection()) {
            blocker.setAutoCommit(false);
            long blockerId = lockPaper(blocker);
            try {
                var request = worker.submit(() -> editorCall(mvc, editorRequest(key)));
                awaitPrimaryWait("papers", null, blockerId, 1);
                assertLockConflict(request.get(8, TimeUnit.SECONDS), 1205);
                assertUnchanged(before);
            } finally {
                blocker.rollback();
            }
        } finally {
            worker.shutdownNow();
            assertThat(worker.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
        var retry = editorCall(mvc, editorRequest(key));
        assertCommitted(key, retry);
        assertThat(journal()).containsExactly(log(20, 16));
        assertReplay(mvc, key, retry);
    }

    @Test
    void timeoutWhileWaitingOnSameKeyDoesNotAffectTheFirstRequestOrItsResponse() throws Exception {
        seed(20);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var workers = Executors.newFixedThreadPool(2);
        var firstStaged = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var firstConnection = new AtomicLong();
        try {
            var first = workers.submit(() -> context.getBean(CoordinatedOperations.class).duringCompletion(() -> {
                firstConnection.set(connectionId());
                firstStaged.countDown();
                await(releaseFirst);
            }, () -> editorCall(mvc, editorRequest(key))));
            await(firstStaged);
            var second = workers.submit(() -> editorCall(mvc, editorRequest(key)));
            awaitPrimaryWait("paper_write_requests", null, firstConnection.get(), 1);
            assertLockConflict(second.get(8, TimeUnit.SECONDS), 1205);
            assertUnchanged(before);
            releaseFirst.countDown();
            var success = first.get(8, TimeUnit.SECONDS);
            assertCommitted(key, success);
            assertThat(journal()).containsExactly(log(20, 16));
            assertReplay(mvc, key, success);
        } finally {
            releaseFirst.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void innodbChoosesTheEditorAsDeadlockVictimAndSameKeyCanBeRetried() throws Exception {
        seed(20);
        var before = paperState();
        UUID key = UUID.randomUUID();
        MockMvc mvc = editorMvc();
        var worker = Executors.newSingleThreadExecutor();
        jdbc.execute("create table paper_deadlock_weight (id int primary key, marker int) engine=InnoDB");
        try {
            for (int id = 1; id <= 32; id++) {
                jdbc.update("insert into paper_deadlock_weight values (?, 0)", id);
            }
            try (var blocker = context.getBean(DataSource.class).getConnection()) {
                blocker.setAutoCommit(false);
                try {
                    long blockerId = lockPaper(blocker);
                    // InnoDB prefers rolling back the smaller transaction. The editor has inserted just the reservation.
                    try (var statement = blocker.createStatement()) {
                        assertThat(statement.executeUpdate("update paper_deadlock_weight set marker=1")).isEqualTo(32);
                    }
                    var request = worker.submit(() -> editorCall(mvc, editorRequest(key)));
                    awaitPrimaryWait("papers", null, blockerId, 1);
                    try (var cycle = blocker.prepareStatement("""
                            select actor_id from paper_write_requests
                            where actor_id=7 and operation_key=unhex(?) for update
                            """)) {
                        cycle.setQueryTimeout(6);
                        cycle.setString(1, key.toString().replace("-", ""));
                        try (var result = cycle.executeQuery()) {
                            assertThat(result.next()).isFalse();
                        }
                    }
                    assertLockConflict(request.get(8, TimeUnit.SECONDS), 1213);
                    assertUnchanged(before);
                } finally {
                    blocker.rollback();
                }
            }
        } finally {
            worker.shutdownNow();
            assertThat(worker.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
            jdbc.execute("drop table paper_deadlock_weight");
        }
        var retry = editorCall(mvc, editorRequest(key));
        assertCommitted(key, retry);
        assertThat(journal()).containsExactly(log(20, 16));
        assertReplay(mvc, key, retry);
    }

    private static ObjectMapper mapper() {
        return context.getBean(ObjectMapper.class);
    }

    private static MockMvc editorMvc() {
        return MockMvcBuilders.standaloneSetup(new PaperEditorController(editor))
                .setControllerAdvice(new PaperWriteErrorHandler()).build();
    }

    private static MvcResult editorCall(MockMvc mvc, MockHttpServletRequestBuilder request) {
        return admin(() -> perform(mvc, request));
    }

    private static MvcResult perform(MockMvc mvc, MockHttpServletRequestBuilder request) {
        try {
            return mvc.perform(request).andReturn();
        } catch (Exception error) {
            throw new AssertionError("Paper HTTP dispatch failed", error);
        }
    }

    private static long lockPaper(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(6);
            try (var locked = statement.executeQuery("select id from papers where id=1 for update")) {
                assertThat(locked.next()).isTrue();
            }
            try (var id = statement.executeQuery("select connection_id()")) {
                assertThat(id.next()).isTrue();
                return id.getLong(1);
            }
        }
    }

    private static void assertSqlError(MvcResult result, int code) {
        Throwable error = result.getResolvedException();
        assertThat(error).isNotNull();
        while (error != null) {
            if (error instanceof SQLException sql && sql.getErrorCode() == code) {
                return;
            }
            error = error.getCause();
        }
        throw new AssertionError("Expected MySQL error " + code, result.getResolvedException());
    }

    private static void assertLockConflict(MvcResult result, int mysqlCode) throws IOException {
        assertSqlError(result, mysqlCode);
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(mapper().readTree(result.getResponse().getContentAsByteArray()).path("code").asText())
                .isEqualTo("PAPER_LOCK_CONFLICT");
    }

    private static void assertUnchanged(List<Map<String, Object>> before) {
        assertThat(paperState()).isEqualTo(before);
        assertThat(journal()).isEmpty();
        assertThat(operations()).isZero();
    }

    private static void assertCommitted(UUID key, MvcResult result) throws IOException {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(stock()).isEqualTo(16);
        assertThat(jdbc.queryForObject("select version from papers where id=1", Long.class)).isEqualTo(1L);
        assertThat(journal()).hasSize(1);
        assertThat(operations()).isEqualTo(1);
        var saved = jdbc.queryForMap("""
                select paper_id, journal_id, response_status, response_type, response_body, completed_at
                from paper_write_requests where actor_id=7 and operation_key=unhex(?)
                """, key.toString().replace("-", ""));
        assertThat(saved.get("paper_id")).isEqualTo(1);
        assertThat(saved.get("journal_id")).isEqualTo(jdbc.queryForObject("select id from paper_logs", Long.class));
        assertThat(((Number) saved.get("response_status")).intValue()).isEqualTo(200);
        assertThat(saved.get("response_type")).isEqualTo("application/json");
        assertThat((byte[]) saved.get("response_body")).isEqualTo(result.getResponse().getContentAsByteArray());
        assertThat(saved.get("completed_at")).isNotNull();
        var response = mapper().readTree(result.getResponse().getContentAsByteArray());
        assertThat(response.path("version").asText()).isEqualTo("1");
        assertThat(response.path("paper").path("sheets").asInt()).isEqualTo(16);
    }

    private static void assertReplay(MockMvc mvc, UUID key, MvcResult original) throws IOException {
        var replay = editorCall(mvc, editorRequest(key));
        assertThat(replay.getResponse().getContentAsByteArray())
                .isEqualTo(original.getResponse().getContentAsByteArray());
        assertCommitted(key, replay);
    }

    private static int operations() {
        return jdbc.queryForObject("select count(*) from paper_write_requests", Integer.class);
    }

    private static PaperEditorService.Command stockCommand(long version, int delta) {
        return new PaperEditorService.Command(version, delta, 1, null);
    }

    private static SavedResponse edit(UUID key, PaperEditorService.Command command) {
        return admin(() -> editor.update(1, key, command, "/api/papers-v2/1"));
    }

    private static SavedResponse delete(UUID key, long version, int officeId) {
        return withAuthority(7, "ROLE_SUPER_ADMIN", () -> deletes.delete(1, key, version, officeId));
    }

    private static void seed(int initial) {
        seed(1, initial);
    }

    private static void seed(int id, int initial) {
        jdbc.update("""
                insert into papers (id, cell, name, density, width, height, sheets, office_id, date_of_changes)
                values (?, 'A-01', 'Бумага', 300, 324, 487, ?, 1, '2025-01-01 12:00:00')
                """, id, initial);
    }

    private static List<Map<String, Object>> paperState() {
        return jdbc.queryForList("select * from papers order by id");
    }

    private static int stock() {
        return jdbc.queryForObject("select sheets from papers where id=1", Integer.class);
    }

    private static List<List<String>> journal() {
        return jdbc.query("select paper_old, paper_update from paper_logs order by id",
                (row, index) -> List.of(row.getString(1), row.getString(2)));
    }

    private static List<String> log(int before, int after) {
        String prefix = "A-01,<br>Бумага,<br>300 г/м2, 324х487 мм, ";
        return List.of(prefix + quantity(before), prefix + quantity(after));
    }

    private static String quantity(int stock) {
        return stock < 0 ? "Без учёта (" + stock + ")" : stock + "л.";
    }

    private static long connectionId() {
        return jdbc.queryForObject("select connection_id()", Long.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for concurrent test", error);
        }
    }

    private static void awaitRecordLock(long waiter, long blocker) throws InterruptedException {
        awaitPrimaryWait("papers", waiter, blocker, 1);
    }

    private static void awaitPrimaryWait(String table, Long waiter, Long blocker, int count) throws InterruptedException {
        boolean mysql57 = jdbc.queryForObject("select version()", String.class).startsWith("5.7.");
        String query = mysql57 ? """
                select count(*) from information_schema.innodb_lock_waits w
                join information_schema.innodb_trx r on r.trx_id=w.requesting_trx_id
                join information_schema.innodb_trx b on b.trx_id=w.blocking_trx_id
                join information_schema.innodb_locks l on l.lock_id=w.requested_lock_id
                where l.lock_table=concat('`', database(), '`.`', ?, '`')
                  and l.lock_index='PRIMARY' and l.lock_type='RECORD'
                  and (? is null or r.trx_mysql_thread_id=?) and (? is null or b.trx_mysql_thread_id=?)
                """ : """
                select count(*) from performance_schema.data_lock_waits w
                join performance_schema.threads r on r.thread_id=w.requesting_thread_id
                join performance_schema.threads b on b.thread_id=w.blocking_thread_id
                join performance_schema.data_locks l on l.engine_lock_id=w.requesting_engine_lock_id
                where l.object_schema=database() and l.object_name=? and l.index_name='PRIMARY' and l.lock_type='RECORD'
                  and (? is null or r.processlist_id=?) and (? is null or b.processlist_id=?)
                """;
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        do {
            // MySQL 5.7 reuses the InnoDB transaction cache if it was read within the last 100 ms.
            Thread.sleep(mysql57 ? 200 : 25);
            Integer matches = jdbc.queryForObject(query, Integer.class, table, waiter, waiter, blocker, blocker);
            if (matches != null && matches >= count) {
                return;
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Expected InnoDB record lock waits on " + table + ".PRIMARY");
    }

    private static <T> T admin(Supplier<T> action) {
        return withAuthority("ROLE_ADMIN", action);
    }

    private static void superAdmin(Runnable action) {
        withAuthority("ROLE_SUPER_ADMIN", () -> { action.run(); return null; });
    }

    private static <T> T withAuthority(String authority, Supplier<T> action) {
        return withAuthority(7, authority, action);
    }

    private static <T> T withAuthority(int actorId, String authority, Supplier<T> action) {
        var security = SecurityContextHolder.createEmptyContext();
        var actor = new MyUserDetails(TestAccounts.account(actorId, "paper-it", authority));
        security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, actor.getAuthorities()));
        SecurityContextHolder.setContext(security);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
