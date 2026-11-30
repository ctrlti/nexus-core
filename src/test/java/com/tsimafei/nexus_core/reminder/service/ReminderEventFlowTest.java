package com.tsimafei.nexus_core.reminder.service;

import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.reminder.domain.ReminderEvent;
import com.tsimafei.nexus_core.reminder.repository.ReminderEventRepository;
import com.tsimafei.nexus_core.user.repository.BotUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

// Whole reminder life cycle against the real schema
@SpringBootTest
@Transactional
class ReminderEventFlowTest {

    @MockitoBean
    private TelegramBotsLongPollingApplication telegramBotsLongPollingApplication;

    @Autowired
    private ReminderService reminderService;

    @Autowired
    private ReminderEventRepository eventRepository;

    @Autowired
    private BotUserRepository userRepository;

    // Created by migration V8 from the owner_chat_id placeholder
    private Long owner() {
        return userRepository.findByTelegramId(123456789L).orElseThrow().getId();
    }

    @Test
    void dailyReminder_lifeCycle_shouldBeLoggedInOrder() {
        Reminder daily = reminderService.createDailyReminder(owner(), "Pills", LocalTime.of(9, 0));
        LocalDateTime due = daily.getRemindAt();

        // Event times come from the clock, so the trigger uses the real "now" as the scheduler does
        reminderService.processTriggeredReminder(daily, LocalDateTime.now());
        LocalDateTime snoozeTo = due.plusMinutes(15);
        reminderService.snoozeReminder(owner(), daily.getId(), snoozeTo);
        reminderService.setNagMode(owner(), daily.getId(), 10);
        reminderService.completeOccurrence(owner(), daily.getId());
        reminderService.deleteById(owner(), daily.getId());

        List<ReminderEvent> events = eventRepository.findByReminderIdOrderByEventAtAscIdAsc(daily.getId());
        assertEquals(List.of(
                ReminderEvent.Type.CREATED,
                ReminderEvent.Type.FIRED,
                ReminderEvent.Type.SNOOZED,
                ReminderEvent.Type.NAG_ON,
                ReminderEvent.Type.DONE,
                ReminderEvent.Type.REMOVED), events.stream().map(ReminderEvent::getType).toList());

        assertEquals(due, events.get(0).getTargetAt());
        assertEquals(due, events.get(1).getTargetAt());
        assertEquals(snoozeTo, events.get(2).getTargetAt());
        assertEquals(10, events.get(3).getMinutes());
        assertNull(events.get(4).getTargetAt());
    }

    @Test
    void note_shouldBeLoggedWithoutTargetTime() {
        Reminder note = reminderService.createNote(owner(), "Milk");

        List<ReminderEvent> events = eventRepository.findByReminderIdOrderByEventAtAscIdAsc(note.getId());
        assertEquals(1, events.size());
        assertEquals(ReminderEvent.Type.CREATED, events.get(0).getType());
        assertNull(events.get(0).getTargetAt());
    }
}
