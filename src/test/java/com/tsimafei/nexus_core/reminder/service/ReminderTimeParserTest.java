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
    void todayAndTomorrowWords_shouldWorkInBothLanguages() {
        assertEquals(LocalDateTime.of(2026, 11, 29, 18, 0), ReminderTimeParser.parse("today 18:00", NOW));
        assertEquals(LocalDateTime.of(2026, 11, 29, 18, 0), ReminderTimeParser.parse("Сегодня 18:00", NOW));
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), ReminderTimeParser.parse("tomorrow 9:00", NOW));
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), ReminderTimeParser.parse("завтра 9:00", NOW));
    }

    @Test
    void todayWithPassedTime_shouldBeRejected() {
        assertThrows(ReminderTimeParser.PastTimeException.class, () -> ReminderTimeParser.parse("today 10:00", NOW));
    }

    @Test
    void weekday_shouldBeNextSuchDay() {
        // NOW is Sunday 29.11.2026
        assertEquals(LocalDateTime.of(2026, 12, 4, 10, 0), ReminderTimeParser.parse("fri 10:00", NOW));
        assertEquals(LocalDateTime.of(2026, 11, 30, 10, 0), ReminderTimeParser.parse("пн 10:00", NOW));
        assertEquals(LocalDateTime.of(2026, 12, 1, 10, 0), ReminderTimeParser.parse("Tuesday 10:00", NOW));
    }

    @Test
    void weekdayToday_shouldBeTodayOrNextWeek() {
        assertEquals(LocalDateTime.of(2026, 11, 29, 20, 0), ReminderTimeParser.parse("sun 20:00", NOW));
        assertEquals(LocalDateTime.of(2026, 12, 6, 9, 0), ReminderTimeParser.parse("вс 9:00", NOW));
    }

    @Test
    void relativeTimes_shouldBeAddedToNow() {
        assertEquals(NOW.plusMinutes(30), ReminderTimeParser.parse("30m", NOW));
        assertEquals(NOW.plusMinutes(30), ReminderTimeParser.parse("30м", NOW));
        assertEquals(NOW.plusHours(2), ReminderTimeParser.parse("2h", NOW));
        assertEquals(NOW.plusHours(2), ReminderTimeParser.parse("2Ч", NOW));
        assertEquals(NOW.plusDays(1), ReminderTimeParser.parse("1d", NOW));
        assertEquals(NOW.plusDays(3), ReminderTimeParser.parse("3д", NOW));
    }

    @Test
    void zeroOrUnknownRelative_shouldBeRejected() {
        assertThrows(IllegalArgumentException.class, () -> ReminderTimeParser.parse("0m", NOW));
        assertThrows(DateTimeParseException.class, () -> ReminderTimeParser.parse("5w", NOW));
        assertThrows(DateTimeParseException.class, () -> ReminderTimeParser.parse("someday 10:00", NOW));
    }

    @Test
    void whenTokenCount_shouldCountDayPart() {
        assertEquals(1, ReminderTimeParser.whenTokenCount("18:30"));
        assertEquals(1, ReminderTimeParser.whenTokenCount("30m"));
        assertEquals(2, ReminderTimeParser.whenTokenCount("25.12"));
        assertEquals(2, ReminderTimeParser.whenTokenCount("Tomorrow"));
        assertEquals(2, ReminderTimeParser.whenTokenCount("пт"));
    }

    @Test
    void extraSpaces_shouldBeIgnored() {
        assertEquals(LocalDateTime.of(2026, 12, 25, 10, 0), ReminderTimeParser.parse("  25.12   10:00 ", NOW));
    }
}
