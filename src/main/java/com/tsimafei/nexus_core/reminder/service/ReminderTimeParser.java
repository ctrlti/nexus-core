package com.tsimafei.nexus_core.reminder.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;

// Parses "HH:mm" (today or tomorrow), "dd.MM HH:mm" (this or next year) and "dd.MM.yyyy HH:mm"
public final class ReminderTimeParser {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd.MM").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT);

    public static class PastTimeException extends IllegalArgumentException {
        PastTimeException(LocalDateTime time) {
            super("Time has already passed: " + time);
        }
    }

    private ReminderTimeParser() {
    }

    public static boolean isDate(String token) {
        return token.contains(".");
    }

    public static LocalDateTime parse(String input, LocalDateTime now) {
        String[] parts = input.trim().split("\\s+");

        if (parts.length == 1) {
            LocalTime time = LocalTime.parse(parts[0], TIME);
            LocalDateTime target = now.toLocalDate().atTime(time);
            return target.isAfter(now) ? target : target.plusDays(1);
        }
        if (parts.length != 2) {
            throw new IllegalArgumentException("Expected [date] time: " + input);
        }

        LocalTime time = LocalTime.parse(parts[1], TIME);
        LocalDate today = now.toLocalDate();
        LocalDate date;

        if (parts[0].length() == 5) {
            MonthDay monthDay = MonthDay.parse(parts[0], DAY_MONTH);
            int year = today.getYear();
            // A day earlier this year means next year; 29.02 needs a leap year
            if (!monthDay.isValidYear(year) || monthDay.atYear(year).isBefore(today)) {
                year++;
            }
            if (!monthDay.isValidYear(year)) {
                throw new IllegalArgumentException("No such date in " + year + ": " + parts[0]);
            }
            date = monthDay.atYear(year);
        } else {
            date = LocalDate.parse(parts[0], FULL_DATE);
        }

        LocalDateTime target = date.atTime(time);
        if (!target.isAfter(now)) {
            throw new PastTimeException(target);
        }
        return target;
    }
}
