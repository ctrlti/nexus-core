package com.tsimafei.nexus_core.reminder.service;

import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.reminder.domain.ReminderEvent;
import com.tsimafei.nexus_core.reminder.repository.ReminderEventRepository;
import com.tsimafei.nexus_core.reminder.repository.ReminderRepository;
import com.tsimafei.nexus_core.user.domain.BotUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.time.DayOfWeek;
import java.time.temporal.TemporalAdjusters;

@Service
public class ReminderService {

    private final ReminderRepository reminderRepository;
    private final ReminderEventRepository eventRepository;

    public ReminderService(ReminderRepository reminderRepository, ReminderEventRepository eventRepository) {
        this.reminderRepository = reminderRepository;
        this.eventRepository = eventRepository;
    }

    private Reminder create(Long userId, Reminder reminder) {
        reminder.setUserId(userId);
        Reminder saved = reminderRepository.save(reminder);
        log(saved, ReminderEvent.Type.CREATED, LocalDateTime.now(), saved.getRemindAt(), null);
        return saved;
    }

    private void log(Reminder reminder, ReminderEvent.Type type, LocalDateTime at, LocalDateTime targetAt, Integer minutes) {
        eventRepository.save(new ReminderEvent(reminder.getId(), type, at).targetAt(targetAt).minutes(minutes));
    }

    @Transactional
    public Reminder createNote(Long userId, String text) {
        return create(userId, new Reminder(text, null, "NONE"));
    }

    @Transactional
    public Reminder createOneTimeReminder(Long userId, String text, LocalTime time) {
        LocalDateTime remindAt = LocalDateTime.of(LocalDate.now(), time);
        // if time already passed today, schedule for tomorrow
        if (remindAt.isBefore(LocalDateTime.now())) {
            remindAt = remindAt.plusDays(1);
        }
        return create(userId, new Reminder(text, remindAt, "NONE"));
    }

    @Transactional
    public Reminder createDailyReminder(Long userId, String text, LocalTime time) {
        LocalDateTime remindAt = LocalDateTime.of(LocalDate.now(), time);
        if (remindAt.isBefore(LocalDateTime.now())) {
            remindAt = remindAt.plusDays(1);
        }
        return create(userId, new Reminder(text, remindAt, "DAILY"));
    }

    @Transactional
    public Reminder createMonthlyReminder(Long userId, String text, int dayOfMonth, LocalTime time) {
        if (dayOfMonth < 1 || dayOfMonth > 31) {
            throw new IllegalArgumentException("Day of month must be 1-31: " + dayOfMonth);
        }
        LocalDate today = LocalDate.now();
        LocalDate targetDate = today.withDayOfMonth(Math.min(dayOfMonth, today.lengthOfMonth()));
        LocalDateTime remindAt = LocalDateTime.of(targetDate, time);

        if (remindAt.isBefore(LocalDateTime.now())) {
            LocalDate nextMonth = today.plusMonths(1);
            targetDate = nextMonth.withDayOfMonth(Math.min(dayOfMonth, nextMonth.lengthOfMonth()));
            remindAt = LocalDateTime.of(targetDate, time);
        }

        Reminder reminder = new Reminder(text, remindAt, "MONTHLY");
        reminder.setRepeatDay(dayOfMonth);
        return create(userId, reminder);
    }

    public List<Reminder> getAllActive(Long userId) {
        return reminderRepository.findByUserIdAndActiveTrueOrderByCreatedAtDesc(userId);
    }

    // Order shown in the task list, #1 is the first element:
    // notes (newest first), then one-time reminders (soonest first), then recurring ones
    public List<Reminder> getActiveInListOrder(Long userId) {
        List<Reminder> notes = new ArrayList<>();
        List<Reminder> upcoming = new ArrayList<>();
        List<Reminder> recurring = new ArrayList<>();

        for (Reminder task : getAllActive(userId)) {
            if (task.getRemindAt() == null) {
                notes.add(task);
            } else if (!task.isRecurring()) {
                upcoming.add(task);
            } else {
                recurring.add(task);
            }
        }
        upcoming.sort(Comparator.comparing(Reminder::getRemindAt));

        List<Reminder> ordered = new ArrayList<>(notes);
        ordered.addAll(upcoming);
        ordered.addAll(recurring);
        return ordered;
    }

    public List<Reminder> getDueReminders() {
        return reminderRepository.findDueReminders(LocalDateTime.now(), BotUser.Status.ACTIVE);
    }

    @Transactional
    public Reminder createOneTimeReminder(Long userId, String text, LocalDateTime remindAt) {
        return create(userId, new Reminder(text, remindAt, "NONE"));
    }

    @Transactional
    public void processTriggeredReminder(Reminder reminder) {
        processTriggeredReminder(reminder, LocalDateTime.now());
    }

    void processTriggeredReminder(Reminder reminder, LocalDateTime now) {
        boolean nag = reminder.getNagIntervalMinutes() != null && reminder.getNagIntervalMinutes() > 0;
        boolean extraDue = reminder.getSnoozedUntil() != null && !reminder.getSnoozedUntil().isAfter(now);
        log(reminder, ReminderEvent.Type.FIRED, now, extraDue ? reminder.getSnoozedUntil() : reminder.getRemindAt(), null);

        if (!reminder.isRecurring()) {
            // If nag mode is enabled, keep nagging every X minutes until done
            if (nag) {
                reminder.setRemindAt(now.plusMinutes(reminder.getNagIntervalMinutes()));
            } else {
                reminder.setActive(false);
            }
            reminderRepository.save(reminder);
            return;
        }

        // Regular occurrence: move to the next one in the future, skipping missed ones
        if (reminder.getRemindAt() != null && !reminder.getRemindAt().isAfter(now)) {
            LocalDateTime next = reminder.getRemindAt();
            while (!next.isAfter(now)) {
                next = nextOccurrence(next, reminder);
            }
            reminder.setRemindAt(next);
        }

        reminder.setSnoozedUntil(nag ? now.plusMinutes(reminder.getNagIntervalMinutes()) : null);
        reminderRepository.save(reminder);
    }

    private static LocalDateTime nextOccurrence(LocalDateTime from, Reminder reminder) {
        String interval = reminder.getRepeatInterval();
        return switch (interval.toUpperCase()) {
            case "DAILY" -> from.plusDays(1);
            case "WEEKLY" -> from.plusWeeks(1);
            case "MONTHLY" -> {
                LocalDateTime next = from.plusMonths(1);
                int day = reminder.getRepeatDay() != null ? reminder.getRepeatDay() : from.getDayOfMonth();
                yield next.withDayOfMonth(Math.min(day, next.toLocalDate().lengthOfMonth()));
            }
            default -> throw new IllegalArgumentException("Unknown repeat interval: " + interval);
        };
    }

    @Transactional
    public void setNagMode(Long userId, Long id, int minutes) {
        reminderRepository.findByIdAndUserId(id, userId).ifPresent(reminder -> {
            reminder.setNagIntervalMinutes(minutes);
            LocalDateTime firstNag = LocalDateTime.now().plusMinutes(minutes);
            if (reminder.isRecurring()) {
                reminder.setSnoozedUntil(firstNag);
            } else {
                reminder.setRemindAt(firstNag);
            }
            reminder.setActive(true);
            reminderRepository.save(reminder);
            log(reminder, ReminderEvent.Type.NAG_ON, LocalDateTime.now(), null, minutes);
        });
    }

    // Repeat every N minutes after the next trigger, until Done; the next trigger time stays as it is
    @Transactional
    public void enableNag(Long userId, Long id, int minutes) {
        if (minutes <= 0) {
            throw new IllegalArgumentException("Interval must be positive");
        }
        reminderRepository.findByIdAndUserId(id, userId).ifPresent(reminder -> {
            reminder.setNagIntervalMinutes(minutes);
            reminderRepository.save(reminder);
            log(reminder, ReminderEvent.Type.NAG_ON, LocalDateTime.now(), null, minutes);
        });
    }

    /**
     * "Done" from a notification. A recurring reminder only closes the current
     * occurrence and keeps its schedule; anything else is completed.
     */
    @Transactional
    public Optional<Reminder> completeOccurrence(Long userId, Long id) {
        return reminderRepository.findByIdAndUserId(id, userId).map(reminder -> {
            reminder.setNagIntervalMinutes(null);
            reminder.setSnoozedUntil(null);
            if (!reminder.isRecurring()) {
                reminder.setActive(false);
            }
            log(reminder, ReminderEvent.Type.DONE, LocalDateTime.now(), null, null);
            return reminderRepository.save(reminder);
        });
    }

    public Optional<Reminder> findActive(Long userId, Long id) {
        return reminderRepository.findByIdAndUserId(id, userId).filter(Reminder::isActive);
    }

    // A recurring reminder completed for good, kept apart from a deletion in the history
    @Transactional
    public boolean finishSeries(Long userId, Long id) {
        return reminderRepository.findByIdAndUserId(id, userId).filter(Reminder::isActive).map(r -> {
            r.setActive(false);
            r.setSnoozedUntil(null);
            r.setNagIntervalMinutes(null);
            reminderRepository.save(r);
            log(r, ReminderEvent.Type.FINISHED, LocalDateTime.now(), null, null);
            return true;
        }).orElse(false);
    }

    @Transactional
    public boolean deleteById(Long userId, Long id) {
        return reminderRepository.findByIdAndUserId(id, userId).map(r -> {
            r.setActive(false);
            reminderRepository.save(r);
            log(r, ReminderEvent.Type.REMOVED, LocalDateTime.now(), null, null);
            return true;
        }).orElse(false);
    }

    @Transactional
    public Reminder createWeeklyReminder(Long userId, String text, DayOfWeek dayOfWeek, LocalTime time) {
        LocalDate today = LocalDate.now();
        // find next occurrence of the day of week
        LocalDate targetDate = today.with(TemporalAdjusters.nextOrSame(dayOfWeek));
        LocalDateTime remindAt = LocalDateTime.of(targetDate, time);

        // if the target time today has already passed, schedule for next week
        if (remindAt.isBefore(LocalDateTime.now())) {
            remindAt = remindAt.plusWeeks(1);
        }

        return create(userId, new Reminder(text, remindAt, "WEEKLY"));
    }

    @Transactional
    public void snoozeReminder(Long userId, Long id, LocalDateTime newRemindAt) {
        reminderRepository.findByIdAndUserId(id, userId).ifPresent(reminder -> {
            if (reminder.isRecurring()) {
                reminder.setSnoozedUntil(newRemindAt);
            } else {
                reminder.setRemindAt(newRemindAt);
            }
            reminder.setActive(true);
            reminderRepository.save(reminder);
            log(reminder, ReminderEvent.Type.SNOOZED, LocalDateTime.now(), newRemindAt, null);
        });
    }
}