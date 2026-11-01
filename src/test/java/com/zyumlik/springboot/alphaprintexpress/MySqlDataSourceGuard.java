package com.zyumlik.springboot.alphaprintexpress;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.testcontainers.containers.MySQLContainer;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/** Test-only boundary: no caller, including Hibernate, receives an unverified connection. */
final class MySqlDataSourceGuard extends AbstractDataSource implements AutoCloseable {
    private final HikariDataSource pool;
    private final String expectedUrl;
    private final String expectedUuid;

    static MySqlDataSourceGuard create(MySQLContainer<?> container, Environment environment) {
        // Reject supplied datasource configuration without reading credential values.
        for (String key : new String[]{"spring.datasource.url", "spring.datasource.jndi-name",
                "spring.datasource.username", "spring.datasource.password", "spring.datasource.hikari.jdbc-url",
                "spring.datasource.hikari.data-source-class-name"}) {
            if (environment.containsProperty(key)) throw unsafe("external datasource property: " + key);
        }
        return checked(container, container.getContainerId(), poolFor(container));
    }

    static HikariDataSource poolFor(MySQLContainer<?> container) {
        var pool = new HikariDataSource();
        pool.setPoolName("ape-mysql-it");
        pool.setJdbcUrl(container.getJdbcUrl());
        pool.setUsername(container.getUsername());
        pool.setPassword(container.getPassword());
        pool.setDriverClassName(container.getDriverClassName());
        return pool;
    }

    static MySqlDataSourceGuard checked(MySQLContainer<?> container, String expectedId, HikariDataSource pool) {
        boolean accepted = false;
        try {
            if (!container.isRunning() || expectedId == null || !expectedId.equals(container.getContainerId())) {
                throw unsafe("container identity mismatch");
            }
            var actual = container.getDockerClient().inspectContainerCmd(expectedId).exec();
            if (!expectedId.equals(actual.getId()) || !Boolean.TRUE.equals(actual.getState().getRunning())
                    || !"mysql:5.7.42".equals(actual.getConfig().getImage())
                    || !"true".equals(actual.getConfig().getLabels().get("org.testcontainers"))) {
                throw unsafe("Docker identity mismatch");
            }
            if (!java.util.Set.of("localhost", "127.0.0.1", "::1").contains(container.getHost())
                    || !"ape_security_test".equals(container.getDatabaseName())
                    || !container.getJdbcUrl().equals(pool.getJdbcUrl()) || pool.getDataSource() != null
                    || pool.getDataSourceClassName() != null || pool.getDataSourceJNDI() != null
                    || pool.getConnectionInitSql() != null) {
                throw unsafe("configured datasource mismatch");
            }
            // The UUID is read from this exact Docker container, not from JDBC or a supplied property.
            var identity = container.execInContainer("cat", "/var/lib/mysql/auto.cnf");
            var matcher = java.util.regex.Pattern.compile("(?m)^server-uuid=([0-9a-f-]+)\\s*$")
                    .matcher(identity.getStdout());
            if (identity.getExitCode() != 0 || !matcher.find()) throw unsafe("cannot read container server UUID");
            String uuid = UUID.fromString(matcher.group(1)).toString();
            var guarded = new MySqlDataSourceGuard(pool, container.getJdbcUrl().split("\\?")[0], uuid);
            try (var ignored = guarded.getConnection()) { /* Eager check before DataSource bean is published. */ }
            accepted = true;
            System.out.println("MYSQL_IT_PRE_DDL_GUARD_OK: container=" + expectedId + ", catalog=ape_security_test");
            return guarded;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw unsafe("container identity check interrupted");
        } catch (java.io.IOException | SQLException error) {
            throw unsafe("cannot verify physical test connection");
        } finally {
            if (!accepted) pool.close();
        }
    }

    private MySqlDataSourceGuard(HikariDataSource pool, String expectedUrl, String expectedUuid) {
        this.pool = pool;
        this.expectedUrl = expectedUrl;
        this.expectedUuid = expectedUuid;
    }

    @Override public Connection getConnection() throws SQLException {
        Connection connection = pool.getConnection();
        boolean accepted = false;
        try {
            if (!expectedUrl.equals(connection.getMetaData().getURL().split("\\?")[0])
                    || !"ape_security_test".equals(connection.getCatalog())) {
                throw unsafe("physical JDBC URL or catalog mismatch");
            }
            try (var statement = connection.createStatement();
                 var result = statement.executeQuery("select @@server_uuid, version(), @@default_storage_engine")) {
                if (!result.next() || !expectedUuid.equals(result.getString(1))
                        || !"5.7.42".equals(result.getString(2)) || !"InnoDB".equalsIgnoreCase(result.getString(3))) {
                    throw unsafe("physical server identity mismatch");
                }
            }
            accepted = true;
            return connection;
        } finally { if (!accepted) connection.close(); }
    }

    @Override public Connection getConnection(String username, String password) {
        throw unsafe("per-call credentials forbidden");
    }
    @Override public <T> T unwrap(Class<T> type) throws SQLException { return pool.unwrap(type); }
    @Override public boolean isWrapperFor(Class<?> type) throws SQLException { return pool.isWrapperFor(type); }
    @Override public void close() { pool.close(); }

    static UnsafeDataSourceException unsafe(String reason) { return new UnsafeDataSourceException(reason); }
    static final class UnsafeDataSourceException extends IllegalStateException {
        UnsafeDataSourceException(String reason) { super("Unsafe MySQL test datasource: " + reason); }
    }
}
