package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class AgencyTariffWriteAccess {
    private static final Logger log = LoggerFactory.getLogger(AgencyTariffWriteAccess.class);
    private final UUID launch = UUID.randomUUID();
    private final JdbcTemplate jdbc;
    private final String localDirectory;
    private Path inbox;
    private String permit;

    AgencyTariffWriteAccess(JdbcTemplate jdbc, @Value("${ape.prices.write-control-directory:}") String localDirectory) {
        this.jdbc = jdbc;
        this.localDirectory = localDirectory;
    }

    @PostConstruct
    void start() {
        log.info("Agency tariff writing closed for launch {}", launch);
        if (localDirectory.isEmpty()) return;
        try {
            var parent = Path.of(localDirectory).toAbsolutePath();
            if (!privateDirectory(parent)) throw new IOException("Write control directory must be private");
            inbox = Files.createTempDirectory(parent, "prices-" + launch + "-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            String identity = verifiedDatabase(true);
            log.info("Agency tariff local write control directory {}; database fingerprint {}", inbox, identity);
        } catch (IOException | RuntimeException unavailable) {
            log.warn("Agency tariff writing remains closed: local control or schema check failed");
        }
    }

    public synchronized void requireOpen() {
        if (inbox == null) throw new IllegalStateException("Agency tariff writing closed");
        try {
            if (!privateDirectory(inbox)) throw new IOException("Invalid write control directory");
            String control = consumeCommand();
            if (control != null) {
                permit = null;
                if (control.equals("revoke " + launch)) log.info("Agency tariff permission revoked for {}", launch);
                else {
                    String identity = verifiedDatabase(true);
                    if (control.equals("allow " + launch + " " + identity)) {
                        permit = identity;
                        log.info("Agency tariff permission granted for {}", launch);
                    } else log.warn("Agency tariff permission rejected for {}", launch);
                }
            }
            if (permit == null || !permit.equals(verifiedDatabase(false))) {
                throw new IllegalStateException("Agency tariff writing closed");
            }
        } catch (IOException | RuntimeException failure) {
            permit = null;
            throw new IllegalStateException("Agency tariff writing closed", failure);
        }
    }

    private String consumeCommand() throws IOException {
        var path = inbox.resolve("command");
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
                        .equals(PosixFilePermissions.fromString("rw-------")) || Files.size(path) > 160) {
            throw new IOException("Invalid command file");
        }
        try {
            return Files.readString(path, StandardCharsets.US_ASCII).strip();
        } finally {
            Files.delete(path);
        }
    }

    private static boolean privateDirectory(Path path) throws IOException {
        return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                && Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
                        .equals(PosixFilePermissions.fromString("rwx------"));
    }

    @PreDestroy
    synchronized void stop() {
        permit = null;
        if (inbox == null) return;
        try {
            Files.deleteIfExists(inbox.resolve("command"));
            Files.deleteIfExists(inbox);
        } catch (IOException failure) {
            log.warn("Agency tariff local write control directory could not be removed for {}", launch);
        }
    }

    private String verifiedDatabase(boolean verifySchema) {
        return jdbc.execute((ConnectionCallback<String>) connection -> {
            var meta = connection.getMetaData();
            String db = meta.getDatabaseProductName();
            if (!"MySQL".equals(db) && !"H2".equals(db)) throw new IllegalStateException("Unsupported database");
            try (var sql = connection.createStatement()) {
                if (verifySchema) {
                    sql.executeQuery("SELECT account_instance_uuid FROM users WHERE 1=0").close();
                    sql.executeQuery("SELECT tariff_instance_uuid FROM price_of_lamination_agency WHERE 1=0").close();
                    sql.executeQuery("""
                            SELECT operation_id, actor_id, actor_instance_uuid, tariff_id, tariff_instance_uuid,
                                   request_format, request_hash, state, result_format, result_code, result_body,
                                   created_at, completed_at FROM agency_tariff_operations WHERE 1=0
                            """).close();
                    verifyIdentity(connection, "users", "account_instance_uuid", false);
                    verifyIdentity(connection, "price_of_lamination_agency", "tariff_instance_uuid", false);
                    verifyIdentity(connection, "agency_tariff_operations", "operation_id", true);
                    verifyHistory(sql, "ape_accounts_schema_history", "'1','2','3'", 3);
                    verifyHistory(sql, "ape_prices_schema_history", "'1','2','3','4'", 4);
                    try (var rows = sql.executeQuery("SELECT operation_id FROM agency_tariff_operations WHERE state='CLAIMED' LIMIT 1")) {
                        if (rows.next()) throw new IllegalStateException("Unfinished operation in committed journal");
                    }
                    if ("MySQL".equals(db)) {
                        try (var rows = sql.executeQuery("""
                                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
                                AND table_name IN ('agency_tariff_operations','price_of_lamination_agency','users')
                                AND engine='InnoDB'
                                """)) {
                            if (!rows.next() || rows.getInt(1) != 3) throw new IllegalStateException("Tables must use InnoDB");
                        }
                    }
                }
                String instance = connection.getCatalog();
                if ("MySQL".equals(db)) {
                    try (var result = sql.executeQuery("SELECT @@server_uuid")) {
                        if (!result.next()) throw new IllegalStateException("Unknown database instance");
                        instance += ":" + result.getString(1);
                    }
                }
                return digest(db + "\n" + meta.getDatabaseProductVersion() + "\n" + meta.getURL() + "\n" + instance);
            }
        });
    }

    private static void verifyIdentity(java.sql.Connection connection, String table, String column, boolean primary)
            throws java.sql.SQLException {
        var meta = connection.getMetaData();
        String catalog = connection.getCatalog();
        String schema = connection.getSchema();
        String physicalTable = meta.storesUpperCaseIdentifiers() ? table.toUpperCase(java.util.Locale.ROOT) : table;
        String physicalColumn = meta.storesUpperCaseIdentifiers() ? column.toUpperCase(java.util.Locale.ROOT) : column;
        try (var rows = meta.getColumns(catalog, schema, physicalTable, physicalColumn)) {
            if (!rows.next() || !"BINARY".equalsIgnoreCase(rows.getString("TYPE_NAME"))
                    || rows.getInt("COLUMN_SIZE") != 16
                    || rows.getInt("NULLABLE") != java.sql.DatabaseMetaData.columnNoNulls) {
                throw new IllegalStateException("Invalid UUID column definition");
            }
        }
        try (var rows = meta.getIndexInfo(catalog, schema, physicalTable, true, false)) {
            var indexes = new java.util.HashMap<String, java.util.List<String>>();
            while (rows.next()) {
                String name = rows.getString("INDEX_NAME");
                String field = rows.getString("COLUMN_NAME");
                if (name != null && field != null) {
                    indexes.computeIfAbsent(name, key -> new java.util.ArrayList<>()).add(field);
                }
            }
            if (!indexes.containsValue(java.util.List.of(physicalColumn))) {
                throw new IllegalStateException("Missing unique UUID index");
            }
            if (primary && indexes.size() != 1) throw new IllegalStateException("Unexpected operation uniqueness constraint");
        }
        if (primary) {
            try (var rows = meta.getPrimaryKeys(catalog, schema, physicalTable)) {
                if (!rows.next() || !physicalColumn.equals(rows.getString("COLUMN_NAME")) || rows.next()) {
                    throw new IllegalStateException("Invalid operation primary key");
                }
            }
        }
    }

    private static void verifyHistory(java.sql.Statement sql, String table, String versions, int expected)
            throws java.sql.SQLException {
        try (var result = sql.executeQuery("SELECT COUNT(*) FROM " + table +
                " WHERE success=TRUE AND version IN (" + versions + ")")) {
            if (!result.next() || result.getInt(1) != expected) throw new IllegalStateException("Incomplete schema history");
        }
        try (var result = sql.executeQuery("SELECT COUNT(*) FROM " + table + " WHERE success=FALSE")) {
            if (!result.next() || result.getInt(1) != 0) throw new IllegalStateException("Failed schema history");
        }
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
