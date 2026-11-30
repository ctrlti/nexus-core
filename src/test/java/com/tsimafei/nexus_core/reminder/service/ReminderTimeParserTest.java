package com.tsimafei.nexus_core.reminder.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReminderTimeParserTest {

    // Sunday 29.11.2026 14:00
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 14, 0);

    @Test
    void timeLaterToday_shouldBeToday() {
        assertEquals(LocalDateTime.of(2026, 11, 29, 19, 30), ReminderTimeParser.parse("19:30", NOW));
    }

    @Test
    void timeAlreadyPassed_shouldBeTomorrow() {
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), ReminderTimeParser.parse("09:00", NOW));
    }

    @Test
    void timeEqualToNow_shouldBeTomorrow() {
        assertEquals(LocalDateTime.of(2026, 11, 30, 14, 0), ReminderTimeParser.parse("14:00", NOW));
    }

    @Test
    void singleDigitHour_shouldBeAccepted() {
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 5), ReminderTimeParser.parse("9:05", NOW));
    }

    @Test
    void dayMonthLaterThisYear_shouldBeThisYear() {
        assertEquals(LocalDateTime.of(2026, 12, 25, 10, 0), ReminderTimeParser.parse("25.12 10:00", NOW));
    }

    @Test
    void dayMonthEarlierThisYear_shouldBeNextYear() {
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 0), ReminderTimeParser.parse("05.01 10:00", NOW));
    }

    @Test
    void todayLaterTime_shouldBeToday() {
        assertEquals(LocalDateTime.of(2026, 11, 29, 18, 0), ReminderTimeParser.parse("29.11 18:00", NOW));
    }

    @Test
    void todayPassedTime_shouldBeRejected() {
        assertThrows(ReminderTimeParser.PastTimeException.class, () -> ReminderTimeParser.parse("29.11 10:00", NOW));
    }

    @Test
    void fullDateInPast_shouldBeRejected() {
        assertThrows(ReminderTimeParser.PastTimeException.class, () -> ReminderTimeParser.parse("01.11.2026 10:00", NOW));
    }

    @Test
    void fullDateInFuture_shouldBeAccepted() {
        assertEquals(LocalDateTime.of(2027, 3, 1, 8, 15), ReminderTimeParser.parse("01.03.2027 8:15", NOW));
    }

    @Test
    void leapDay_shouldWaitForLeapYear() {
        // Neither 2026 nor 2027 has 29.02
        assertThrows(IllegalArgumentException.class, () -> ReminderTimeParser.parse("29.02 10:00", NOW));
        // In 2027 the next 29.02 is in 2028
        LocalDateTime now2027 = LocalDateTime.of(2027, 3, 1, 0, 0);
        assertEquals(LocalDateTime.of(2028, 2, 29, 10, 0), ReminderTimeParser.parse("29.02 10:00", now2027));
    }

    @Test
    void impossibleDates_shouldBeRejected() {
        assertThrows(DateTimeParseException.class, () -> ReminderTimeParser.parse("31.02 10:00", NOW));
        assertThrows(DateTimeParseException.class, () -> ReminderTimeParser.parse("31.04.2027 10:00", NOW));
        assertThrows(DateTimeParseException.class, () -> ReminderTimeParser.parse("25:00", NOW));
    }

    @Test
    void extraSpaces_shouldBeIgnored() {
        assertEquals(LocalDateTime.of(2026, 12, 25, 10, 0), ReminderTimeParser.parse("  25.12   10:00 ", NOW));
    }
}
