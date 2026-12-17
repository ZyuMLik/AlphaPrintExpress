CREATE TRIGGER tariffs_immutable_instance BEFORE UPDATE ON price_of_lamination_agency FOR EACH ROW AS
'org.h2.api.Trigger create() {
    return new org.h2.api.Trigger() {
        private int index;
        public void init(java.sql.Connection connection, String schema, String trigger, String table,
                         boolean before, int type) throws java.sql.SQLException {
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT * FROM price_of_lamination_agency WHERE 1=0")) {
                for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++)
                    if ("tariff_instance_uuid".equalsIgnoreCase(rows.getMetaData().getColumnName(i))) index = i - 1;
            }
        }
        public void fire(java.sql.Connection connection, Object[] oldRow, Object[] newRow)
                throws java.sql.SQLException {
            if (!java.util.Objects.deepEquals(oldRow[index], newRow[index]))
                throw new java.sql.SQLException("Tariff instance UUID is immutable", "45000");
        }
    };
}';
