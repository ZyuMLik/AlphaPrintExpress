package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsServiceImpl;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaperWriteMySqlIT {
    private static final PaperFields ORIGINAL = new PaperFields("A-01", "Бумага", 300, 324, 487, 1);
    private static final PaperFields MOVED = new PaperFields("B-01", "Пластик", 200, 330, 480, 2);
    private static AnnotationConfigApplicationContext context;
    private static PaperWriteService writer;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableMethodSecurity
    @EnableJpaRepositories(basePackageClasses = PaperRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = {PaperRepository.class, OfficeRepository.class, PaperLogsRepository.class}))
    @Import({PaperWriteService.class, PaperLogsServiceImpl.class})
    static class Config {
        @Bean PaperWriteMySqlFixture mysql() throws Exception {
            return new PaperWriteMySqlFixture();
        }

        @Bean HikariDataSource dataSource(PaperWriteMySqlFixture mysql) {
            return mysql.dataSource();
        }

        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setManagedTypes(PersistenceManagedTypes.of(
                    Paper.class.getName(), Office.class.getName(), PaperLogs.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-only",
                    "hibernate.dialect.storage_engine", "innodb", "hibernate.hbm2ddl.halt_on_error", true));
            return factory;
        }

        @Bean JpaTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }
    }

    @BeforeAll
    static void startDatabase() {
        context = new AnnotationConfigApplicationContext(Config.class);
        writer = context.getBean(PaperWriteService.class);
        jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        transaction = new TransactionTemplate(context.getBean(JpaTransactionManager.class));
        transaction.setTimeout(15);
        assertThat(jdbc.queryForList("select engine from information_schema.tables where table_schema=database()",
                String.class)).containsExactly("InnoDB", "InnoDB", "InnoDB");
    }

    @AfterAll
    static void stopDatabase() {
        if (context != null) {
            var mysql = context.getBean(PaperWriteMySqlFixture.class);
            context.close();
            assertThat(mysql.isClosed()).as("temporary MySQL process and data are removed").isTrue();
        }
    }

    @BeforeEach
    void resetFixtures() {
        jdbc.update("delete from paper_logs");
        jdbc.update("delete from papers");
        jdbc.update("delete from offices");
        jdbc.update("insert into offices (id, office) values (1, 'Крылова'), (2, 'Маркса')");
    }

    @ParameterizedTest(name = "{0} with deltas {1} and {2}")
    @CsvSource({"20, 5, 7, 25, 32, false", "19, -9, -10, 10, 0, false", "5, -4, -4, 1, 1, true"})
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
    void rejectsIllegalDeltasWithoutChangingAnyFields(int initial, int delta, PaperWriteException.Reason reason) {
        seed(initial);
        var before = paperState();
        assertThatThrownBy(() -> admin(() -> writer.update(1, MOVED, delta)))
                .isInstanceOfSatisfying(PaperWriteException.class, ex -> assertThat(ex.reason()).isEqualTo(reason));
        assertThat(paperState()).isEqualTo(before);
        assertThat(journal()).isEmpty();
    }

    @Test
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
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        do {
            Integer matches = jdbc.queryForObject("""
                    select count(*) from performance_schema.data_lock_waits w
                    join performance_schema.threads r on r.thread_id=w.requesting_thread_id
                    join performance_schema.threads b on b.thread_id=w.blocking_thread_id
                    join performance_schema.data_locks l on l.engine_lock_id=w.requesting_engine_lock_id
                    where r.processlist_id=? and b.processlist_id=? and l.object_schema=database()
                      and l.object_name='papers' and l.index_name='PRIMARY' and l.lock_type='RECORD'
                    """, Integer.class, waiter, blocker);
            if (matches != null && matches > 0) {
                return;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("No InnoDB record lock wait on papers.PRIMARY between test connections");
    }

    private static <T> T admin(Supplier<T> action) {
        return withAuthority("ROLE_ADMIN", action);
    }

    private static void superAdmin(Runnable action) {
        withAuthority("ROLE_SUPER_ADMIN", () -> { action.run(); return null; });
    }

    private static <T> T withAuthority(String authority, Supplier<T> action) {
        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(new UsernamePasswordAuthenticationToken("paper-it", null,
                AuthorityUtils.createAuthorityList(authority)));
        SecurityContextHolder.setContext(security);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
