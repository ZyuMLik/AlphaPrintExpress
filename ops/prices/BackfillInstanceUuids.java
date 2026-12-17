import java.nio.ByteBuffer;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

/** Run explicitly after the nullable columns exist and all writers have been stopped. */
class BackfillInstanceUuids {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected accounts|prices and verified database catalog");
        String table;
        String column;
        switch (args[0]) {
            case "accounts" -> { table = "users"; column = "account_instance_uuid"; }
            case "prices" -> { table = "price_of_lamination_agency"; column = "tariff_instance_uuid"; }
            default -> throw new IllegalArgumentException("Unsupported migration scope");
        }
        String jdbc = Objects.requireNonNull(System.getenv("APE_IDENTITY_JDBC_URL"));
        String user = Objects.requireNonNull(System.getenv("APE_IDENTITY_JDBC_USER"));
        String password = Objects.requireNonNull(System.getenv("APE_IDENTITY_JDBC_PASSWORD"));
        try (var connection = DriverManager.getConnection(jdbc, user, password)) {
            if (!args[1].equals(connection.getCatalog())) throw new IllegalStateException("Unexpected database catalog");
            connection.setAutoCommit(false);
            while (true) {
                var ids = new ArrayList<Integer>();
                try (var sql = connection.createStatement();
                     var rows = sql.executeQuery("SELECT id FROM " + table + " WHERE " + column + " IS NULL ORDER BY id LIMIT 250")) {
                    while (rows.next()) ids.add(rows.getInt(1));
                }
                if (ids.isEmpty()) break;
                try (var update = connection.prepareStatement("UPDATE " + table + " SET " + column +
                        " = ? WHERE id = ? AND " + column + " IS NULL")) {
                    for (int id : ids) {
                        UUID uuid = UUID.randomUUID();
                        update.setBytes(1, ByteBuffer.allocate(16)
                                .putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array());
                        update.setInt(2, id);
                        if (update.executeUpdate() != 1) throw new IllegalStateException("Another writer modified the migration cohort");
                    }
                    connection.commit();
                } catch (Exception failure) {
                    connection.rollback();
                    throw failure;
                }
            }
        }
    }
}
