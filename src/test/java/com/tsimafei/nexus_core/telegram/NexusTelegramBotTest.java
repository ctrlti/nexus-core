package com.tsimafei.nexus_core.telegram;

import com.tsimafei.nexus_core.finance.service.FinanceService;
import com.tsimafei.nexus_core.reminder.service.ReminderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class NexusTelegramBotTest {

    private static final long CHAT_ID = 123456789L;

    private ReminderService reminderService;
    private NexusTelegramBot bot;

    @BeforeEach
    void setUp() {
        reminderService = mock(ReminderService.class);
        bot = new NexusTelegramBot("token", String.valueOf(CHAT_ID),
                mock(FinanceService.class), reminderService, mock(TelegramClient.class));
    }

    @Test
    void menuButton_whileWaitingForNote_shouldNotSaveIt() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("⬅️ Main Menu"));

        verify(reminderService, never()).createNote(anyString());
    }

    @Test
    void command_whileWaitingForNote_shouldNotSaveIt() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("/tasks"));

        verify(reminderService, never()).createNote(anyString());
    }

    @Test
    void plainText_whileWaitingForNote_shouldSaveIt() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("Buy milk"));

        verify(reminderService).createNote("Buy milk");
    }

    @Test
    void noteAfterCancelledInput_shouldNotBeTreatedAsNote() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("⬅️ Main Menu"));
        bot.consume(textUpdate("Buy milk"));

        verify(reminderService, never()).createNote(anyString());
    }

    private static Update textUpdate(String text) {
        Message message = new Message();
        message.setChat(Chat.builder().id(CHAT_ID).type("private").build());
        message.setText(text);

        Update update = new Update();
        update.setMessage(message);
        return update;
    }
}
