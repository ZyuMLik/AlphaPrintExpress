package com.zyumlik.springboot.alphaprintexpress;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Owns a fresh MySQL process and never takes a JDBC URL or credentials from configuration. */
final class PaperWriteMySqlFixture implements AutoCloseable {
    static final String SCHEMA = "ape_paper_write_test";
    private static final String USER = "paper_write_it";
    private final Path directory;
    private final String password = UUID.randomUUID().toString();
    private Process server;
    private String jdbcUrl;
    private String verifiedUuid;

    PaperWriteMySqlFixture() throws Exception {
        directory = Files.createTempDirectory("ape-paper-write-mysql-");
        try {
            start();
        } catch (Exception failure) {
            try {
                close();
            } catch (Exception cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private void start() throws Exception {
        Path data = directory.resolve("data");
        String executable = System.getProperty("ape.paper.mysql.binary", "/usr/sbin/mysqld");
        Process init = process(List.of(executable, "--no-defaults", "--initialize-insecure",
                "--datadir=" + data, "--innodb-buffer-pool-size=32M",
                "--log-error=" + directory.resolve("initialize.log"))).start();
        if (!init.waitFor(60, TimeUnit.SECONDS)) {
            if (!init.destroyForcibly().waitFor(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The isolated MySQL initializer did not stop");
            }
            throw new IllegalStateException("Timed out initializing isolated MySQL");
        }
        if (init.exitValue() != 0) {
            throw new IllegalStateException("Failed to initialize isolated MySQL");
        }
        String uuid = Files.readAllLines(data.resolve("auto.cnf")).stream()
                .filter(line -> line.startsWith("server-uuid=")).map(line -> line.substring("server-uuid=".length()))
                .findFirst().orElseThrow();
        Path seed = Files.createFile(directory.resolve("init.sql"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(seed, """
                ALTER USER 'root'@'localhost' IDENTIFIED BY '%s';
                CREATE DATABASE %s CHARACTER SET utf8mb4;
                CREATE USER '%s'@'127.0.0.1' IDENTIFIED BY '%s';
                GRANT ALL ON %s.* TO '%s'@'127.0.0.1';
                GRANT SELECT ON performance_schema.* TO '%s'@'127.0.0.1';
                GRANT SHUTDOWN ON *.* TO '%s'@'127.0.0.1';
                """.formatted(UUID.randomUUID(), SCHEMA, USER, password, SCHEMA, USER, USER, USER));
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        jdbcUrl = "jdbc:mysql://127.0.0.1:" + port + "/" + SCHEMA
                + "?connectTimeout=500&socketTimeout=15000&allowPublicKeyRetrieval=true&sslMode=DISABLED";
        server = process(List.of(executable, "--no-defaults", "--datadir=" + data,
                "--bind-address=127.0.0.1", "--port=" + port, "--mysqlx=OFF", "--skip-log-bin",
                "--socket=" + directory.resolve("mysql.sock"), "--pid-file=" + directory.resolve("mysql.pid"),
                "--log-error=" + directory.resolve("server.log"), "--init-file=" + seed,
                "--innodb-buffer-pool-size=32M", "--max-connections=16", "--table-open-cache=128",
                "--default-storage-engine=InnoDB", "--transaction-isolation=REPEATABLE-READ")).start();
        try {
            verifyServer(uuid, data);
            verifiedUuid = uuid;
        } finally {
            Files.deleteIfExists(seed);
        }
    }

    private ProcessBuilder process(List<String> command) {
        var builder = new ProcessBuilder(command).directory(directory.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        return builder;
    }

    private void verifyServer(String uuid, Path data) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (server.isAlive() && System.nanoTime() < deadline) {
            try (var connection = DriverManager.getConnection(jdbcUrl, USER, password);
                 var statement = connection.createStatement();
                 var identity = statement.executeQuery("select @@server_uuid, database(), @@datadir, "
                         + "@@default_storage_engine, @@transaction_isolation")) {
                if (!identity.next() || !uuid.equals(identity.getString(1)) || !SCHEMA.equals(identity.getString(2))
                        || !data.equals(Path.of(identity.getString(3))) || !"InnoDB".equals(identity.getString(4))
                        || !"REPEATABLE-READ".equals(identity.getString(5))) {
                    throw new IllegalStateException("Isolated MySQL identity check failed before DDL");
                }
                return;
            } catch (SQLException notReady) {
                Thread.sleep(100);
            }
        }
        throw new IllegalStateException("The isolated MySQL process did not become ready");
    }

    HikariDataSource dataSource() {
        var pool = new HikariDataSource();
        pool.setJdbcUrl(jdbcUrl);
        pool.setUsername(USER);
        pool.setPassword(password);
        pool.setMaximumPoolSize(8);
        return pool;
    }

    private boolean requestShutdown() {
        if (verifiedUuid == null) {
            return false;
        }
        try (var connection = DriverManager.getConnection(jdbcUrl, USER, password);
             var statement = connection.createStatement()) {
            try (var identity = statement.executeQuery("select @@server_uuid, database()")) {
                if (!identity.next() || !verifiedUuid.equals(identity.getString(1)) || !SCHEMA.equals(identity.getString(2))) {
                    return false;
                }
            }
            statement.execute("SHUTDOWN");
            return true;
        } catch (SQLException failedShutdown) {
            return false;
        }
    }

    boolean isClosed() {
        return !Files.exists(directory);
    }

    @Override
    public void close() throws IOException, InterruptedException {
        if (server != null && server.isAlive()) {
            if (!requestShutdown()) {
                server.destroy();
            }
            if (!server.waitFor(15, TimeUnit.SECONDS)) {
                if (!server.destroyForcibly().waitFor(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("The isolated MySQL process did not stop");
                }
            }
        }
        try (var files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }
}
