package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.*;

class AgencyTariffWriteAccessTest {
    @TempDir Path directory;

    @Test
    void permissionRequiresExplicitGrantAndCannotSurviveRestartOrMoveBetweenDatabases() throws Exception {
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        try (var first = source(); var other = source()) {
            var jdbc = new JdbcTemplate(first);
            var app = new AgencyTariffWriteAccess(jdbc, directory.toString());
            var restarted = new AgencyTariffWriteAccess(jdbc, directory.toString());
            var secondDatabase = new AgencyTariffWriteAccess(new JdbcTemplate(other), directory.toString());
            try {
                var inbox = start(app);
                var launch = launch(inbox);
                String identity = identity(first);
                assertThatThrownBy(app::requireOpen).isInstanceOf(IllegalStateException.class);
                command(inbox, "allow " + launch + " " + identity);
                app.requireOpen();
                var fresh = start(restarted);
                command(fresh, "allow " + launch + " " + identity);
                assertThatThrownBy(restarted::requireOpen).isInstanceOf(IllegalStateException.class);
                var foreign = start(secondDatabase);
                command(foreign, "allow " + launch(foreign) + " " + identity);
                assertThatThrownBy(secondDatabase::requireOpen).isInstanceOf(IllegalStateException.class);
                command(inbox, "revoke " + launch);
                assertThatThrownBy(app::requireOpen).isInstanceOf(IllegalStateException.class);
                jdbc.execute("DROP TABLE agency_tariff_operations");
                command(inbox, "allow " + launch + " " + identity);
                assertThatThrownBy(app::requireOpen).isInstanceOf(IllegalStateException.class);
            } finally {
                secondDatabase.stop();
                restarted.stop();
                app.stop();
            }
        }
    }

    private Path start(AgencyTariffWriteAccess access) throws Exception {
        java.util.Set<Path> prior;
        try (var files = Files.list(directory)) { prior = java.util.Set.copyOf(files.toList()); }
        access.start();
        try (var files = Files.list(directory)) {
            return files.filter(path -> !prior.contains(path)).findFirst().orElseThrow();
        }
    }

    private static String launch(Path inbox) {
        return inbox.getFileName().toString().substring(7, 43);
    }

    private static void command(Path inbox, String text) throws Exception {
        var path = Files.createFile(inbox.resolve("command"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(path, text);
    }

    private static SingleConnectionDataSource source() throws Exception {
        String name = "ape_gate_" + UUID.randomUUID().toString().replace("-", "");
        var db = new SingleConnectionDataSource("jdbc:h2:mem:" + name + ";MODE=MySQL", "sa", "", true);
        var jdbc = new JdbcTemplate(db);
        assertThat(db.getConnection().getMetaData().getURL()).isEqualTo("jdbc:h2:mem:" + name);
        jdbc.execute("CREATE TABLE users(account_instance_uuid BINARY(16) NOT NULL UNIQUE)");
        jdbc.execute("CREATE TABLE price_of_lamination_agency(tariff_instance_uuid BINARY(16) NOT NULL UNIQUE)");
        jdbc.execute(Files.readString(Path.of("db/migrations/prices/common/V4__create_agency_tariff_operations.sql"))
                .replace("${agencyEngine}", ""));
        jdbc.execute("CREATE TABLE ape_accounts_schema_history(version VARCHAR(5), success BOOLEAN)");
        jdbc.execute("CREATE TABLE ape_prices_schema_history(version VARCHAR(5), success BOOLEAN)");
        jdbc.execute("INSERT INTO ape_accounts_schema_history VALUES ('1',TRUE),('2',TRUE),('3',TRUE)");
        jdbc.execute("INSERT INTO ape_prices_schema_history VALUES ('1',TRUE),('2',TRUE),('3',TRUE),('4',TRUE)");
        return db;
    }

    private static String identity(SingleConnectionDataSource db) throws Exception {
        try (var connection = db.getConnection()) {
            var meta = connection.getMetaData();
            var value = meta.getDatabaseProductName() + "\n" + meta.getDatabaseProductVersion() + "\n"
                    + meta.getURL() + "\n" + connection.getCatalog();
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
