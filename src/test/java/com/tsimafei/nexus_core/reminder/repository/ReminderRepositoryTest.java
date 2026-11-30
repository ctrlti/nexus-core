package com.tsimafei.nexus_core.reminder.repository;

import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.repository.BotUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@Transactional
class ReminderRepositoryTest {

    @MockitoBean
    private TelegramBotsLongPollingApplication telegramBotsLongPollingApplication;

    @Autowired
    private ReminderRepository reminderRepository;

    @Autowired
    private BotUserRepository userRepository;

    @Test
    void findDueReminders_shouldIncludeSnoozedRecurring() {
        LocalDateTime now = LocalDateTime.of(2026, 8, 29, 10, 0);

        Reminder snoozed = new Reminder("snoozed", now.plusDays(1), "DAILY");
        snoozed.setSnoozedUntil(now.minusMinutes(1));
        Reminder regular = new Reminder("regular", now.minusMinutes(1), "NONE");
        Reminder later = new Reminder("later", now.plusDays(1), "DAILY");
        later.setSnoozedUntil(now.plusMinutes(5));
        Reminder inactive = new Reminder("inactive", now.minusMinutes(1), "NONE");
        inactive.setActive(false);
        Long owner = userRepository.findByTelegramId(123456789L).orElseThrow().getId();
        List.of(snoozed, regular, later, inactive).forEach(r -> r.setUserId(owner));
        reminderRepository.saveAll(List.of(snoozed, regular, later, inactive));

        List<String> due = reminderRepository.findDueReminders(now, BotUser.Status.ACTIVE).stream()
                .map(Reminder::getText)
                .sorted()
                .toList();

        assertEquals(List.of("regular", "snoozed"), due);
    }
}
