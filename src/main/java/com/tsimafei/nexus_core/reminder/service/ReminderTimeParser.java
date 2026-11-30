package com.tsimafei.nexus_core.reminder.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Parses reminder times typed by the user, in English or Russian:
// "18:30", "25.12 10:00", "25.12.2027 10:00", "tomorrow 9:00", "fri 10:00", "30m", "2h", "1d"
public final class ReminderTimeParser {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd.MM").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern RELATIVE = Pattern.compile("(\\d{1,4})([mhdмчд])");

    private static final Map<String, Integer> DAY_OFFSETS = Map.of(
            "today", 0, "сегодня", 0,
            "tomorrow", 1, "завтра", 1);

    private static final Map<String, DayOfWeek> WEEKDAYS = Map.ofEntries(
            Map.entry("mon", DayOfWeek.MONDAY), Map.entry("monday", DayOfWeek.MONDAY), Map.entry("пн", DayOfWeek.MONDAY),
            Map.entry("tue", DayOfWeek.TUESDAY), Map.entry("tuesday", DayOfWeek.TUESDAY), Map.entry("вт", DayOfWeek.TUESDAY),
            Map.entry("wed", DayOfWeek.WEDNESDAY), Map.entry("wednesday", DayOfWeek.WEDNESDAY), Map.entry("ср", DayOfWeek.WEDNESDAY),
            Map.entry("thu", DayOfWeek.THURSDAY), Map.entry("thursday", DayOfWeek.THURSDAY), Map.entry("чт", DayOfWeek.THURSDAY),
            Map.entry("fri", DayOfWeek.FRIDAY), Map.entry("friday", DayOfWeek.FRIDAY), Map.entry("пт", DayOfWeek.FRIDAY),
            Map.entry("sat", DayOfWeek.SATURDAY), Map.entry("saturday", DayOfWeek.SATURDAY), Map.entry("сб", DayOfWeek.SATURDAY),
            Map.entry("sun", DayOfWeek.SUNDAY), Map.entry("sunday", DayOfWeek.SUNDAY), Map.entry("вс", DayOfWeek.SUNDAY));

    public static class PastTimeException extends IllegalArgumentException {
        PastTimeException(LocalDateTime time) {
            super("Time has already passed: " + time);
        }
    }

    private ReminderTimeParser() {
    }

    // How many leading tokens of "<when> <text>" describe the time: "fri 10:00 text" -> 2, "18:30 text" -> 1
    public static int whenTokenCount(String firstToken) {
        String token = firstToken.toLowerCase(Locale.ROOT);
        boolean dayPart = token.contains(".") || DAY_OFFSETS.containsKey(token) || WEEKDAYS.containsKey(token);
        return dayPart ? 2 : 1;
    }

    public static LocalTime parseTime(String token) {
        return LocalTime.parse(token, TIME);
    }

    public static Optional<DayOfWeek> parseDayOfWeek(String token) {
        return Optional.ofNullable(WEEKDAYS.get(token.toLowerCase(Locale.ROOT)));
    }

    public static LocalDateTime parse(String input, LocalDateTime now) {
        String[] parts = input.trim().toLowerCase(Locale.ROOT).split("\\s+");

        if (parts.length == 1) {
            Matcher relative = RELATIVE.matcher(parts[0]);
            if (relative.matches()) {
                return relativeTime(Integer.parseInt(relative.group(1)), relative.group(2), now);
            }
            LocalTime time = LocalTime.parse(parts[0], TIME);
            LocalDateTime target = now.toLocalDate().atTime(time);
            return target.isAfter(now) ? target : target.plusDays(1);
        }
        if (parts.length != 2) {
            throw new IllegalArgumentException("Expected [day] time: " + input);
        }

        LocalTime time = LocalTime.parse(parts[1], TIME);
        LocalDate today = now.toLocalDate();

        Integer offset = DAY_OFFSETS.get(parts[0]);
        if (offset != null) {
            return notInPast(today.plusDays(offset).atTime(time), now);
        }

        DayOfWeek weekday = WEEKDAYS.get(parts[0]);
        if (weekday != null) {
            // Today if the time is still ahead, otherwise the same day next week
            LocalDateTime target = today.with(TemporalAdjusters.nextOrSame(weekday)).atTime(time);
            return target.isAfter(now) ? target : target.plusWeeks(1);
        }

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
        return notInPast(date.atTime(time), now);
    }

    private static LocalDateTime relativeTime(int amount, String unit, LocalDateTime now) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Amount must be positive: " + amount);
        }
        return switch (unit) {
            case "m", "м" -> now.plusMinutes(amount);
            case "h", "ч" -> now.plusHours(amount);
            default -> now.plusDays(amount);
        };
    }

    private static LocalDateTime notInPast(LocalDateTime target, LocalDateTime now) {
        if (!target.isAfter(now)) {
            throw new PastTimeException(target);
        }
        return target;
    }
}
