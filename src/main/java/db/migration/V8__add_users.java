package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

// Adds users; existing accounts and reminders go to the owner (placeholder owner_chat_id = AUTHORIZED_CHAT_ID).
// Java, not SQL: the unique constraint on accounts.name is named differently in PostgreSQL and H2.
public class V8__add_users extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        String ownerValue = context.getConfiguration().getPlaceholders().get("owner_chat_id");
        long ownerChatId;
        try {
            ownerChatId = Long.parseLong(ownerValue == null ? "" : ownerValue.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("AUTHORIZED_CHAT_ID must be set to the owner's Telegram id to migrate to users");
        }

        Connection connection = context.getConnection();
        try (Statement st = connection.createStatement()) {
            st.execute("""
                    CREATE TABLE users (
                        id BIGSERIAL PRIMARY KEY,
                        telegram_id BIGINT NOT NULL UNIQUE,
                        first_name VARCHAR(255),
                        username VARCHAR(255),
                        status VARCHAR(20) NOT NULL,
                        is_admin BOOLEAN NOT NULL DEFAULT FALSE,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )""");
        }

        long ownerId;
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO users (telegram_id, status, is_admin) VALUES (?, 'ACTIVE', TRUE)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, ownerChatId);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                ownerId = keys.getLong(1);
            }
        }

        for (String table : List.of("accounts", "reminders")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE " + table + " ADD COLUMN user_id BIGINT REFERENCES users(id)");
                st.execute("UPDATE " + table + " SET user_id = " + ownerId);
                st.execute("ALTER TABLE " + table + " ALTER COLUMN user_id SET NOT NULL");
                st.execute("CREATE INDEX idx_" + table + "_user ON " + table + " (user_id)");
            }
        }

        // Account names were unique globally, now per user
        for (String constraint : uniqueConstraintsOnColumn(connection, "accounts", "name")) {
            try (Statement st = connection.createStatement()) {
                st.execute("ALTER TABLE accounts DROP CONSTRAINT \"" + constraint + "\"");
            }
        }
        try (Statement st = connection.createStatement()) {
            st.execute("ALTER TABLE accounts ADD CONSTRAINT uq_accounts_user_name UNIQUE (user_id, name)");
        }
    }

    private static List<String> uniqueConstraintsOnColumn(Connection connection, String table, String column) throws SQLException {
        String sql = """
                SELECT tc.constraint_name
                FROM information_schema.table_constraints tc
                JOIN information_schema.key_column_usage kcu
                  ON kcu.constraint_name = tc.constraint_name AND kcu.table_name = tc.table_name
                WHERE LOWER(tc.table_name) = ? AND tc.constraint_type = 'UNIQUE'
                GROUP BY tc.constraint_name
                HAVING COUNT(*) = 1 AND MAX(LOWER(kcu.column_name)) = ?""";
        List<String> names = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
        }
        return names;
    }
}
