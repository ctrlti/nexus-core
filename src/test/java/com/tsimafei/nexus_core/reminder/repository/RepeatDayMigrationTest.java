package com.tsimafei.nexus_core.reminder.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepeatDayMigrationTest {

    private static final String URL = "jdbc:h2:mem:repeat_day;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";

    @Test
    void v6_shouldFillRepeatDayForExistingMonthlyReminders() throws Exception {
        Flyway.configure().dataSource(URL, "sa", "").target("5").load().migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO reminders (text, remind_at, repeat_interval) VALUES "
                    + "('rent', TIMESTAMP '2026-12-31 12:00:00', 'MONTHLY'), "
                    + "('pills', TIMESTAMP '2026-12-15 09:00:00', 'DAILY')");

            Flyway.configure().dataSource(URL, "sa", "").placeholders(java.util.Map.of("owner_chat_id", "42")).load().migrate();

            ResultSet rs = statement.executeQuery("SELECT text, repeat_day FROM reminders ORDER BY text");
            assertTrue(rs.next());
            assertEquals("pills", rs.getString("text"));
            rs.getInt("repeat_day");
            assertTrue(rs.wasNull());
            assertTrue(rs.next());
            assertEquals("rent", rs.getString("text"));
            assertEquals(31, rs.getInt("repeat_day"));
        }
    }
}
