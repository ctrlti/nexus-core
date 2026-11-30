package com.tsimafei.nexus_core.reminder.service;

import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.reminder.domain.ReminderEvent;
import com.tsimafei.nexus_core.reminder.repository.ReminderEventRepository;
import com.tsimafei.nexus_core.reminder.repository.ReminderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReminderServiceTest {

    private static final Long USER = 1L;

    @Mock
    private ReminderRepository reminderRepository;

    @Mock
    private ReminderEventRepository eventRepository;

    private ReminderService reminderService;

    @BeforeEach
    void setUp() {
        reminderService = new ReminderService(reminderRepository, eventRepository);
    }

    @Test
    void createNote_shouldSaveNoteWithNoRemindAt() {
        when(reminderRepository.save(any(Reminder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Reminder note = reminderService.createNote(USER, "Buy milk");

        assertNotNull(note);
        assertEquals("Buy milk", note.getText());
        assertNull(note.getRemindAt());
        assertEquals("NONE", note.getRepeatInterval());
        assertTrue(note.isActive());
        verify(reminderRepository).save(any(Reminder.class));
    }

    @Test
    void createOneTimeReminder_shouldScheduleForTomorrow_ifTimeAlreadyPassed() {
        when(reminderRepository.save(any(Reminder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // Set time 1 hour in the past
        LocalTime pastTime = LocalTime.now().minusHours(1);
        Reminder reminder = reminderService.createOneTimeReminder(USER, "Doctor visit", pastTime);

        assertNotNull(reminder.getRemindAt());
        assertTrue(reminder.getRemindAt().isAfter(LocalDateTime.now()));
        assertEquals("NONE", reminder.getRepeatInterval());
    }

    @Test
    void processTriggeredReminder_shouldDeactivate_whenNoRepeat() {
        Reminder reminder = new Reminder("Meeting", LocalDateTime.now(), "NONE");

        reminderService.processTriggeredReminder(reminder);

        assertFalse(reminder.isActive());
        verify(reminderRepository).save(reminder);
    }

    @Test
    void processTriggeredReminder_shouldShiftDaily_whenIntervalIsDaily() {
        LocalDateTime scheduledTime = LocalDateTime.of(2026, 8, 29, 10, 0);
        Reminder reminder = new Reminder("Standup", scheduledTime, "DAILY");

        reminderService.processTriggeredReminder(reminder, scheduledTime.plusSeconds(20));

        assertTrue(reminder.isActive());
        assertEquals(scheduledTime.plusDays(1), reminder.getRemindAt());
        verify(reminderRepository).save(reminder);
    }

    @Test
    void processTriggeredReminder_shouldSkipMissedOccurrences() {
        LocalDateTime scheduledTime = LocalDateTime.of(2026, 8, 29, 10, 0);
        Reminder reminder = new Reminder("Standup", scheduledTime, "DAILY");

        // Bot was down for three days
        reminderService.processTriggeredReminder(reminder, scheduledTime.plusDays(3).plusHours(2));

        assertEquals(scheduledTime.plusDays(4), reminder.getRemindAt());
    }

    @Test
    void snoozeRecurring_shouldNotMoveSchedule() {
        LocalDateTime scheduledTime = LocalDateTime.of(2026, 8, 29, 9, 0);
        Reminder reminder = new Reminder("Pills", scheduledTime, "DAILY");

        // Regular trigger at 09:00, then snoozed for one hour
        reminderService.processTriggeredReminder(reminder, scheduledTime);
        when(reminderRepository.findByIdAndUserId(1L, USER)).thenReturn(Optional.of(reminder));
        reminderService.snoozeReminder(USER, 1L, scheduledTime.plusHours(1));

        assertEquals(scheduledTime.plusDays(1), reminder.getRemindAt());
        assertEquals(scheduledTime.plusHours(1), reminder.getSnoozedUntil());

        // Snoozed trigger at 10:00 keeps tomorrow at 09:00
        reminderService.processTriggeredReminder(reminder, scheduledTime.plusHours(1));

        assertEquals(scheduledTime.plusDays(1), reminder.getRemindAt());
        assertNull(reminder.getSnoozedUntil());
        assertTrue(reminder.isActive());
    }

    @Test
    void nagRecurring_shouldRepeatWithoutMovingSchedule() {
        LocalDateTime scheduledTime = LocalDateTime.of(2026, 8, 29, 9, 0);
        Reminder reminder = new Reminder("Pills", scheduledTime.plusDays(1), "DAILY");
        reminder.setNagIntervalMinutes(15);

        reminderService.processTriggeredReminder(reminder, scheduledTime.plusMinutes(15));

        assertEquals(scheduledTime.plusDays(1), reminder.getRemindAt());
        assertEquals(scheduledTime.plusMinutes(30), reminder.getSnoozedUntil());
    }

    @Test
    void completeOccurrence_recurring_shouldKeepSeriesAndStopNag() {
        LocalDateTime next = LocalDateTime.of(2026, 8, 30, 9, 0);
        Reminder reminder = new Reminder("Pills", next, "WEEKLY");
        reminder.setNagIntervalMinutes(15);
        reminder.setSnoozedUntil(next.minusHours(20));
        when(reminderRepository.findByIdAndUserId(1L, USER)).thenReturn(Optional.of(reminder));
        when(reminderRepository.save(any(Reminder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Reminder done = reminderService.completeOccurrence(USER, 1L).orElseThrow();

        assertTrue(done.isActive());
        assertEquals(next, done.getRemindAt());
        assertNull(done.getSnoozedUntil());
        assertNull(done.getNagIntervalMinutes());
    }

    @Test
    void firedRecurring_shouldLogOccurrenceTime() {
        LocalDateTime scheduled = LocalDateTime.of(2026, 8, 29, 9, 0);
        Reminder reminder = new Reminder("Pills", scheduled, "DAILY");
        reminder.setId(5L);

        reminderService.processTriggeredReminder(reminder, scheduled.plusSeconds(20));

        ArgumentCaptor<ReminderEvent> event = ArgumentCaptor.forClass(ReminderEvent.class);
        verify(eventRepository).save(event.capture());
        assertEquals(5L, event.getValue().getReminderId());
        assertEquals(ReminderEvent.Type.FIRED, event.getValue().getType());
        assertEquals(scheduled, event.getValue().getTargetAt());
    }

    @Test
    void snoozedTrigger_shouldLogSnoozeTime() {
        LocalDateTime scheduled = LocalDateTime.of(2026, 8, 30, 9, 0);
        Reminder reminder = new Reminder("Pills", scheduled, "DAILY");
        reminder.setSnoozedUntil(scheduled.minusHours(23));

        reminderService.processTriggeredReminder(reminder, scheduled.minusHours(23));

        ArgumentCaptor<ReminderEvent> event = ArgumentCaptor.forClass(ReminderEvent.class);
        verify(eventRepository).save(event.capture());
        assertEquals(scheduled.minusHours(23), event.getValue().getTargetAt());
    }

    @Test
    void nagAndRemove_shouldBeLogged() {
        Reminder reminder = new Reminder("Call", LocalDateTime.now(), "NONE");
        reminder.setId(9L);
        when(reminderRepository.findByIdAndUserId(9L, USER)).thenReturn(Optional.of(reminder));

        reminderService.setNagMode(USER, 9L, 20);
        reminderService.deleteById(USER, 9L);

        ArgumentCaptor<ReminderEvent> events = ArgumentCaptor.forClass(ReminderEvent.class);
        verify(eventRepository, times(2)).save(events.capture());
        assertEquals(ReminderEvent.Type.NAG_ON, events.getAllValues().get(0).getType());
        assertEquals(20, events.getAllValues().get(0).getMinutes());
        assertEquals(ReminderEvent.Type.REMOVED, events.getAllValues().get(1).getType());
    }

    @Test
    void enableNag_shouldKeepNextTriggerTime() {
        LocalDateTime snoozedTo = LocalDateTime.of(2026, 12, 1, 9, 0);
        Reminder daily = new Reminder("Pills", LocalDateTime.of(2026, 12, 2, 8, 0), "DAILY");
        daily.setSnoozedUntil(snoozedTo);
        when(reminderRepository.findByIdAndUserId(3L, USER)).thenReturn(Optional.of(daily));

        reminderService.enableNag(USER, 3L, 30);

        assertEquals(30, daily.getNagIntervalMinutes());
        assertEquals(snoozedTo, daily.getSnoozedUntil());
        assertEquals(LocalDateTime.of(2026, 12, 2, 8, 0), daily.getRemindAt());
        verify(eventRepository).save(any(ReminderEvent.class));
    }

    @Test
    void finishSeries_shouldDeactivateAndLogFinished() {
        Reminder daily = new Reminder("Pills", LocalDateTime.of(2026, 12, 2, 9, 0), "DAILY");
        daily.setNagIntervalMinutes(10);
        when(reminderRepository.findByIdAndUserId(4L, USER)).thenReturn(Optional.of(daily));

        assertTrue(reminderService.finishSeries(USER, 4L));

        assertFalse(daily.isActive());
        assertNull(daily.getNagIntervalMinutes());
        ArgumentCaptor<ReminderEvent> event = ArgumentCaptor.forClass(ReminderEvent.class);
        verify(eventRepository).save(event.capture());
        assertEquals(ReminderEvent.Type.FINISHED, event.getValue().getType());
    }

    @Test
    void finishSeries_ofSomeoneElse_shouldDoNothing() {
        when(reminderRepository.findByIdAndUserId(4L, USER)).thenReturn(Optional.empty());

        assertFalse(reminderService.finishSeries(USER, 4L));
        verify(eventRepository, never()).save(any());
    }

    @Test
    void monthlyOn31st_shouldReturnTo31stAfterShortMonths() {
        LocalDateTime jan31 = LocalDateTime.of(2027, 1, 31, 12, 0);
        Reminder rent = new Reminder("Rent", jan31, "MONTHLY");
        rent.setRepeatDay(31);

        reminderService.processTriggeredReminder(rent, jan31);
        assertEquals(LocalDateTime.of(2027, 2, 28, 12, 0), rent.getRemindAt());

        reminderService.processTriggeredReminder(rent, rent.getRemindAt());
        assertEquals(LocalDateTime.of(2027, 3, 31, 12, 0), rent.getRemindAt());

        reminderService.processTriggeredReminder(rent, rent.getRemindAt());
        assertEquals(LocalDateTime.of(2027, 4, 30, 12, 0), rent.getRemindAt());
    }

    @Test
    void createMonthlyReminder_shouldStoreDayAndRejectInvalidDay() {
        when(reminderRepository.save(any(Reminder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(31, reminderService.createMonthlyReminder(USER, "Rent", 31, LocalTime.NOON).getRepeatDay());
        assertThrows(IllegalArgumentException.class, () -> reminderService.createMonthlyReminder(USER, "Rent", 0, LocalTime.NOON));
        assertThrows(IllegalArgumentException.class, () -> reminderService.createMonthlyReminder(USER, "Rent", 32, LocalTime.NOON));
    }

    @Test
    void getActiveInListOrder_shouldPutNotesThenSoonestThenRecurring() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 1, 9, 0);
        Reminder daily = new Reminder("daily", base, "DAILY");
        Reminder later = new Reminder("later", base.plusDays(2), "NONE");
        Reminder note = new Reminder("note", null, "NONE");
        Reminder sooner = new Reminder("sooner", base.plusHours(1), "NONE");
        // Repository returns newest first
        when(reminderRepository.findByUserIdAndActiveTrueOrderByCreatedAtDesc(USER)).thenReturn(List.of(daily, later, note, sooner));

        List<String> texts = reminderService.getActiveInListOrder(USER).stream().map(Reminder::getText).toList();

        assertEquals(List.of("note", "sooner", "later", "daily"), texts);
    }

    @Test
    void completeOccurrence_oneTime_shouldDeactivate() {
        Reminder reminder = new Reminder("Call", LocalDateTime.now(), "NONE");
        when(reminderRepository.findByIdAndUserId(1L, USER)).thenReturn(Optional.of(reminder));
        when(reminderRepository.save(any(Reminder.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertFalse(reminderService.completeOccurrence(USER, 1L).orElseThrow().isActive());
    }

    @Test
    void snoozeReminder_shouldUpdateRemindAtAndKeepActive() {
        Reminder existing = new Reminder("Task", LocalDateTime.now(), "NONE");
        when(reminderRepository.findByIdAndUserId(1L, USER)).thenReturn(Optional.of(existing));

        LocalDateTime newTime = LocalDateTime.now().plusMinutes(15);
        reminderService.snoozeReminder(USER, 1L, newTime);

        assertEquals(newTime, existing.getRemindAt());
        assertTrue(existing.isActive());
        verify(reminderRepository).save(existing);
    }
}