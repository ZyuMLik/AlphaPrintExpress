package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.h2.tools.RunScript;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class AgencyIdentityMigrationTest {
    @Test
    void h2IdentityMigrationKeepsNumericIdsAndEnforcesBothImmutableUuids() throws Exception {
        String prefix = "jdbc:h2:mem:ape_identity_" + UUID.randomUUID().toString().replace("-", "");
        try (var db = DriverManager.getConnection(prefix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
             var sql = db.createStatement()) {
            assertThat(db.getMetaData().getURL()).isEqualTo(prefix);
            sql.execute("CREATE TABLE users(id INT PRIMARY KEY)");
            sql.execute("CREATE TABLE price_of_lamination_agency(id INT PRIMARY KEY)");
            for (String module : new String[]{"accounts", "prices"}) {
                var files = Path.of("db/migrations", module);
                String table = module.equals("accounts") ? "users" : "price_of_lamination_agency";
                String column = module.equals("accounts") ? "account_instance_uuid" : "tariff_instance_uuid";
                var id = AgencyTariffOperationFormat.uuid(UUID.randomUUID());
                sql.execute("INSERT INTO " + table + " VALUES (11)");
                run(db, files.resolve("common"), "V1__");
                try (var backfill = db.prepareStatement("UPDATE " + table + " SET " + column + "=? WHERE " +
                        column + " IS NULL")) {
                    backfill.setBytes(1, id);
                    assertThat(backfill.executeUpdate()).isEqualTo(1);
                    assertThat(backfill.executeUpdate()).isZero();
                }
                run(db, files.resolve("common"), "V2__");
                run(db, files.resolve("h2"), "V3__");
                assertThatThrownBy(() -> sql.execute("UPDATE " + table + " SET " + column + "=NULL WHERE id=11"))
                        .isInstanceOf(SQLException.class);
                try (var insert = db.prepareStatement("INSERT INTO " + table + " (id," + column + ") VALUES (12,?)")) {
                    insert.setBytes(1, id);
                    assertThatThrownBy(insert::executeUpdate).isInstanceOf(SQLException.class);
                }
                try (var update = db.prepareStatement("UPDATE " + table + " SET " + column + "=? WHERE id=11")) {
                    update.setBytes(1, AgencyTariffOperationFormat.uuid(UUID.randomUUID()));
                    assertThatThrownBy(update::executeUpdate).isInstanceOf(SQLException.class)
                            .hasMessageContaining("UUID is immutable");
                }
            }
            run(db, Path.of("db/migrations/prices/common"), "V4__");
            try (var result = sql.executeQuery("SELECT COUNT(*) FROM agency_tariff_operations")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isZero();
            }
        }
    }

    private static void run(java.sql.Connection db, Path dir, String prefix) throws Exception {
        Path file;
        try (var files = Files.list(dir)) {
            file = files.filter(path -> path.getFileName().toString().startsWith(prefix)).findFirst().orElseThrow();
        }
        RunScript.execute(db, new StringReader(Files.readString(file).replace("${agencyEngine}", "")));
    }
}
