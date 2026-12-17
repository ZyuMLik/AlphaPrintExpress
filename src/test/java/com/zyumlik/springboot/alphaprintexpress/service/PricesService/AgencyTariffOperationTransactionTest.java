package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffOperationFormat.uuid;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.config.location=optional:classpath:/agency-operations-test-no-config/",
        "spring.datasource.url=jdbc:h2:mem:ape_operation_tx;MODE=MySQL;LOCK_TIMEOUT=900;DB_CLOSE_ON_EXIT=FALSE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
        "APE_REMEMBER_ME_KEY=synthetic-only-operation-transaction-key"
})
class AgencyTariffOperationTransactionTest {
    private static final Prices OLD = new Prices(40, 35, 29, 22, 18, 13, 9);
    private static final Prices NEW = new Prices(61, 43, 34, 30, 25, 16, 11);
    private static final UUID FILM = UUID.fromString("00000000-0000-4000-8000-000000000011");

    @Autowired DataSource dataSource;
    @Autowired EntityManagerFactory persistence;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired AgencyLaminationTariffEditor editor;
    private AgencyTariffOperationStore store;
    private AgencyTariffOperations service;
    private AgencyTariffOperations.Command command;

    @BeforeEach
    void fixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).isEqualTo("jdbc:h2:mem:ape_operation_tx");
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("H2");
        }
        jdbc.execute("DROP TABLE IF EXISTS agency_tariff_operations");
        jdbc.execute(Files.readString(Path.of("db/migrations/prices/common/V4__create_agency_tariff_operations.sql"))
                .replace("${agencyEngine}", ""));
        jdbc.update("delete from price_of_lamination_agency");
        jdbc.update("""
                INSERT INTO price_of_lamination_agency
                (id, name, microns, tariff_instance_uuid, circulation_up_to1, circulation_up_to10,
                 circulation_up_to25, circulation_up_to50, circulation_up_to100, circulation_up_to250,
                 circulation_up_to500) VALUES (11,'Synthetic AT film',125,?,40,35,29,22,18,13,9)
                """, uuid(FILM));
        store = spy(new AgencyTariffOperationStore(jdbc));
        service = service(new JpaTransactionManager(persistence));
        command = new AgencyTariffOperations.Command(UUID.randomUUID(), 7, UUID.randomUUID(), 11, FILM,
                new AgencyLaminationTariffUpdate(OLD, NEW));
    }

    private AgencyTariffOperations service(JpaTransactionManager manager) {
        manager.setDataSource(dataSource);
        manager.afterPropertiesSet();
        return new AgencyTariffOperations(store, editor, mock(AgencyTariffWriteAccess.class), manager);
    }

    @ParameterizedTest(name = "AT-01,02,03,13 rollback after terminal result was set={0}")
    @ValueSource(booleans = {false, true})
    void flushedPricesAndLogSharePhysicalTransactionAndRollback(boolean afterCompletion) {
        doAnswer(call -> {
            long jdbcSession = jdbc.queryForObject("SELECT SESSION_ID()", Long.class);
            long jpaSession = entityManager.unwrap(Session.class).doReturningWork(AgencyTariffOperationTransactionTest::session);
            assertThat(jdbcSession).isEqualTo(jpaSession);
            assertThat(store.current(command).prices()).isEqualTo(NEW);
            if (afterCompletion) call.callRealMethod();
            assertPrices(OLD);
            throw new IllegalStateException("Synthetic failure before commit");
        }).when(store).complete(any());
        assertThatThrownBy(() -> service.execute(command, false)).isInstanceOf(IllegalStateException.class);
        assertNoReservation();
    }

    @ParameterizedTest(name = "AT-04,13 COMMIT was applied={0}")
    @ValueSource(booleans = {false, true})
    void lostCommitAcknowledgementPreservesActualDatabaseOutcome(boolean committed) {
        var failOnce = new AtomicBoolean(true);
        var failing = service(new JpaTransactionManager(persistence) {
            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                if (!failOnce.getAndSet(false)) {
                    super.doCommit(status);
                    return;
                }
                if (committed) super.doCommit(status);
                else super.doRollback(status);
                throw new TransactionSystemException("Synthetic COMMIT acknowledgement lost");
            }
        });
        assertThatThrownBy(() -> failing.execute(command, false)).isInstanceOf(TransactionSystemException.class);
        assertPrices(committed ? NEW : OLD);
        assertNoClaimed();
        assertThat(service.execute(command, true).operation().state()).isEqualTo(committed ?
                AgencyTariffOperations.State.APPLIED : AgencyTariffOperations.State.CLOSED);
    }

    @Test
    void at05LockTimeoutRollsBackReservationAndTariffs() throws Exception {
        var reserved = new AtomicLong();
        doAnswer(call -> {
            boolean result = (boolean) call.callRealMethod();
            reserved.set(jdbc.queryForObject("SELECT SESSION_ID()", Long.class));
            return result;
        }).when(store).reserve(any(), any());
        var executor = Executors.newSingleThreadExecutor();
        try (var lock = dataSource.getConnection(); var query = lock.createStatement()) {
            lock.setAutoCommit(false);
            query.executeQuery("SELECT id FROM price_of_lamination_agency WHERE id=11 FOR UPDATE").close();
            long holder = session(lock);
            try {
                var put = executor.submit(() -> catchThrowable(() -> service.execute(command, false)));
                await().pollInterval(Duration.ofMillis(15)).atMost(Duration.ofSeconds(2))
                        .until(() -> reserved.get() != 0 && waiters(holder) == 1);
                assertThat(put.get(5, TimeUnit.SECONDS)).isInstanceOf(RuntimeException.class);
                assertNoReservation();
            } finally {
                lock.rollback();
            }
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(service.execute(command, true).operation().state()).isEqualTo(AgencyTariffOperations.State.CLOSED);
    }

    @Test
    void at07RollbackCompletesBeforeReplay() {
        service.execute(command, true);
        var rollbackCompleted = new AtomicBoolean();
        var observed = service(new JpaTransactionManager(persistence) {
            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                super.doRollback(status);
                rollbackCompleted.set(true);
            }
        });
        doAnswer(call -> {
            assertThat(rollbackCompleted).isTrue();
            return call.callRealMethod();
        }).when(store).load(any());
        assertThat(observed.execute(command, false).operation().state()).isEqualTo(AgencyTariffOperations.State.CLOSED);
        assertPrices(OLD);
    }

    @ParameterizedTest(name = "AT-08,09 rollback original PUT={0}")
    @ValueSource(booleans = {false, true})
    void competingReconciliationsObserveOneTerminalResult(boolean rollBackPut) throws Exception {
        var reserved = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = new AtomicLong();
        doAnswer(call -> {
            var result = call.<AgencyTariffOperations.Result>getArgument(0);
            if (result.state() == AgencyTariffOperations.State.APPLIED) {
                holder.set(jdbc.queryForObject("SELECT SESSION_ID()", Long.class));
                reserved.countDown();
                assertThat(release.await(4, TimeUnit.SECONDS)).isTrue();
                if (rollBackPut) throw new IllegalStateException("Synthetic original PUT rollback");
            }
            return call.callRealMethod();
        }).when(store).complete(any());
        var executor = Executors.newFixedThreadPool(3);
        try {
            var put = executor.submit(() -> catchThrowable(() -> service.execute(command, false)));
            assertThat(reserved.await(3, TimeUnit.SECONDS)).isTrue();
            var post1 = executor.submit(() -> service.execute(command, true));
            var post2 = executor.submit(() -> service.execute(command, true));
            waitForReservation(holder.get(), 2);
            assertPrices(OLD);
            release.countDown();
            assertThat(put.get(5, TimeUnit.SECONDS) != null).isEqualTo(rollBackPut);
            var expected = rollBackPut ? AgencyTariffOperations.State.CLOSED : AgencyTariffOperations.State.APPLIED;
            assertThat(post1.get(5, TimeUnit.SECONDS).operation().state()).isEqualTo(expected);
            assertThat(post2.get(5, TimeUnit.SECONDS).operation().state()).isEqualTo(expected);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertPrices(rollBackPut ? OLD : NEW);
        assertNoClaimed();
        assertThat(jdbc.queryForList("SELECT state FROM agency_tariff_operations", String.class))
                .containsExactly(rollBackPut ? "CLOSED" : "APPLIED");
    }

    @ParameterizedTest(name = "concurrent duplicate PUT with changed body={0}")
    @ValueSource(booleans = {false, true})
    void duplicatePutNeverAppliesTwice(boolean changed) throws Exception {
        var reserved = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = new AtomicLong();
        doAnswer(call -> {
            holder.set(jdbc.queryForObject("SELECT SESSION_ID()", Long.class));
            reserved.countDown();
            assertThat(release.await(4, TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(store).complete(any());
        var duplicate = changed ? new AgencyTariffOperations.Command(command.id(), command.actor(),
                command.accountInstanceUuid(), command.tariffId(), command.tariffInstanceUuid(),
                new AgencyLaminationTariffUpdate(OLD, OLD)) : command;
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> service.execute(command, false));
            assertThat(reserved.await(3, TimeUnit.SECONDS)).isTrue();
            var replay = executor.submit(() -> catchThrowable(() -> service.execute(duplicate, false)));
            waitForReservation(holder.get(), 1);
            assertPrices(OLD);
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).operation().state()).isEqualTo(AgencyTariffOperations.State.APPLIED);
            if (changed) {
                assertThat(replay.get(5, TimeUnit.SECONDS)).isInstanceOfSatisfying(
                        AgencyTariffOperations.BindingException.class, rejected ->
                                assertThat(rejected.reason()).isEqualTo(AgencyTariffOperations.Rejection.IDEMPOTENCY_KEY_REUSED));
            } else assertThat(replay.get(5, TimeUnit.SECONDS)).isNull();
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        verify(store, times(1)).complete(any());
        assertPrices(NEW);
        assertNoClaimed();
    }

    private void waitForReservation(long holder, int expected) {
        await().pollInterval(Duration.ofMillis(10)).atMost(Duration.ofSeconds(2)).until(() ->
                jdbc.queryForObject("""
                        SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE SESSION_ID<>SESSION_ID()
                        AND SESSION_ID<>? AND LOWER(EXECUTING_STATEMENT) LIKE 'insert into agency_tariff_operations%'
                        """, Integer.class, holder) == expected);
    }

    @Test
    void at11CurrentReadFailureAfterCommitAndAt12UnknownResult() {
        doThrow(new IllegalStateException("Synthetic current read unavailable")).doCallRealMethod()
                .when(store).current(any());
        assertThatThrownBy(() -> service.execute(command, false)).isInstanceOf(IllegalStateException.class);
        assertPrices(NEW);
        assertThat(service.execute(command, true).operation().state()).isEqualTo(AgencyTariffOperations.State.APPLIED);
        jdbc.update("UPDATE agency_tariff_operations SET result_format=2");
        assertThatThrownBy(() -> service.execute(command, true)).isInstanceOf(IllegalStateException.class);
        jdbc.update("UPDATE agency_tariff_operations SET result_format=1,state='UNKNOWN'");
        assertThatThrownBy(() -> service.execute(command, true)).isInstanceOf(IllegalStateException.class);
        jdbc.update("UPDATE agency_tariff_operations SET state='APPLIED',result_body=?", new byte[]{1});
        assertThatThrownBy(() -> service.execute(command, false)).isInstanceOf(IllegalStateException.class);
        assertPrices(NEW);
        assertNoClaimed();
    }

    @Test
    void at14InvalidCompletionCountAndAt15MissingLogFailClosed() {
        doAnswer(call -> {
            jdbc.update("DELETE FROM agency_tariff_operations");
            return call.callRealMethod();
        }).when(store).complete(any());
        assertThatThrownBy(() -> service.execute(command, false)).isInstanceOf(IllegalStateException.class);
        assertNoReservation();
        jdbc.execute("DROP TABLE agency_tariff_operations");
        assertThatThrownBy(() -> service.execute(command, false)).isInstanceOf(RuntimeException.class);
        assertPrices(OLD);
    }

    private int waiters(long holder) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID=?", Integer.class, holder);
    }

    private void assertNoReservation() {
        assertPrices(OLD);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations", Integer.class)).isZero();
        assertNoClaimed();
    }

    private void assertNoClaimed() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agency_tariff_operations WHERE state='CLAIMED'", Integer.class)).isZero();
    }

    private void assertPrices(Prices expected) {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var prices = statement.executeQuery("""
                     SELECT circulation_up_to1,circulation_up_to10,circulation_up_to25,circulation_up_to50,
                            circulation_up_to100,circulation_up_to250,circulation_up_to500
                     FROM price_of_lamination_agency WHERE id=11
                     """)) {
            assertThat(prices.next()).isTrue();
            assertThat(new Prices(prices.getInt(1), prices.getInt(2), prices.getInt(3), prices.getInt(4),
                    prices.getInt(5), prices.getInt(6), prices.getInt(7))).isEqualTo(expected);
        } catch (SQLException failure) {
            throw new AssertionError(failure);
        }
    }

    private static long session(Connection connection) throws SQLException {
        try (var query = connection.createStatement(); var rows = query.executeQuery("SELECT SESSION_ID()")) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
