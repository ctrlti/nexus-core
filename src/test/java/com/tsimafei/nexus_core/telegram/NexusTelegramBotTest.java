package com.tsimafei.nexus_core.telegram;

import com.tsimafei.nexus_core.finance.service.FinanceService;
import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.reminder.service.ReminderService;
import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NexusTelegramBotTest {

    private static final long CHAT_ID = 123456789L;
    private static final Long USER = 1L;
    private static final int MENU_MESSAGE_ID = 42;

    private ReminderService reminderService;
    private FinanceService financeService;
    private UserService userService;
    private BotUser owner;
    private TelegramClient telegramClient;
    private NexusTelegramBot bot;

    @BeforeEach
    void setUp() {
        reminderService = mock(ReminderService.class);
        telegramClient = mock(TelegramClient.class);
        userService = mock(UserService.class);
        owner = new BotUser(CHAT_ID, "Owner", null, BotUser.Status.ACTIVE);
        owner.setId(USER);
        when(userService.findByTelegramId(CHAT_ID)).thenReturn(Optional.of(owner));
        when(userService.findById(USER)).thenReturn(Optional.of(owner));
        when(userService.getAdmins()).thenReturn(List.of(owner));
        financeService = mock(FinanceService.class);
        bot = new NexusTelegramBot("token", financeService, reminderService, userService, telegramClient);
    }

    @Test
    void esc_shouldEscapeHtmlOnly() {
        assertEquals("a &lt;b&gt; &amp; _c_ *d* `e` [f]", NexusTelegramBot.esc("a <b> & _c_ *d* `e` [f]"));
        assertEquals("", NexusTelegramBot.esc(null));
    }

    @Test
    void dueReminder_withSpecialChars_shouldBeSentAsEscapedHtml() throws Exception {
        Reminder reminder = reminder(1L, "buy_milk *now* [x] <tag> & `code`");
        when(reminderService.getDueReminders()).thenReturn(List.of(reminder));

        bot.checkAndSendReminders();

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        assertEquals("HTML", sent.getValue().getParseMode());
        assertTrue(sent.getValue().getText().endsWith("buy_milk *now* [x] &lt;tag&gt; &amp; `code`"));
        verify(reminderService).processTriggeredReminder(reminder);
    }

    @Test
    void dueReminder_whenSendFails_shouldStayDue() throws Exception {
        Reminder reminder = reminder(1L, "Call doctor");
        when(reminderService.getDueReminders()).thenReturn(List.of(reminder));
        when(telegramClient.execute(any(SendMessage.class))).thenThrow(new TelegramApiException("network"));

        bot.checkAndSendReminders();

        verify(reminderService, never()).processTriggeredReminder(any());
    }

    @Test
    void taskList_shouldEscapeTaskText() throws Exception {
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(reminder(1L, "<b>not bold</b> & co")));

        bot.consume(textUpdate("/tasks"));

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        assertTrue(sent.getValue().getText().contains("&lt;b&gt;not bold&lt;/b&gt; &amp; co"));
    }

    @Test
    void doneOnRecurringNotification_shouldKeepSeriesAndShowNextTime() throws Exception {
        Reminder daily = new Reminder("Pills", LocalDateTime.of(2026, 8, 30, 9, 0), "DAILY");
        when(reminderService.completeOccurrence(USER, 7L)).thenReturn(Optional.of(daily));

        bot.consume(callbackUpdate("DONE_TASK_7"));

        verify(reminderService, never()).deleteById(any(), any());
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        assertEquals("✅ Done for now. Next: <b>30.08 09:00</b>", sent.getValue().getText());
    }

    @Test
    void handlerError_shouldNotEscapeConsume() {
        when(reminderService.getActiveInListOrder(USER)).thenThrow(new IllegalStateException("db down"));

        assertDoesNotThrow(() -> bot.consume(textUpdate("/tasks")));
    }

    @Test
    void notification_shouldOfferLaterInsteadOfCustomAndNag() throws Exception {
        when(reminderService.getDueReminders()).thenReturn(List.of(reminder(7L, "Call")));

        bot.checkAndSendReminders();

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        var keyboard = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
        List<List<String>> labels = keyboard.getKeyboard().stream()
                .map(row -> row.stream().map(b -> b.getText()).toList())
                .toList();
        assertEquals(List.of(
                List.of("⏰ +15m", "⏰ +1h", "⏰ +3h"),
                List.of("📅 Tomorrow 09:00", "⏱ Later…"),
                List.of("✅ Done")), labels);
    }

    @Test
    void laterAnswer_shouldSnoozeAndOfferRepeat() throws Exception {
        bot.consume(callbackUpdate("SNOOZE_CUSTOM_7"));
        bot.consume(textUpdate("tomorrow 9:00"));

        verify(reminderService).snoozeReminder(USER, 7L, LocalDateTime.now().toLocalDate().plusDays(1).atTime(9, 0));
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        var keyboard = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
        assertEquals(List.of("NAG_10_7", "NAG_30_7", "NAG_60_7"),
                keyboard.getKeyboard().stream().map(row -> row.get(0).getCallbackData()).toList());
    }

    @Test
    void repeatButton_shouldEnableNagWithoutMovingTime() {
        bot.consume(callbackUpdate("NAG_30_7"));

        verify(reminderService).enableNag(USER, 7L, 30);
        verify(reminderService, never()).setNagMode(any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void blockedUser_shouldGetAccessDeniedAndTouchNothing() throws Exception {
        when(userService.findByTelegramId(999L)).thenReturn(Optional.of(stranger(BotUser.Status.BLOCKED)));

        bot.consume(textUpdate(999L, "/tasks"));

        verify(reminderService, never()).getActiveInListOrder(any());
        SendMessage sent = onlyMessage();
        assertEquals("999", sent.getChatId());
        assertEquals("Access denied.", sent.getText());
    }

    @Test
    void pendingUser_shouldBeToldToWait() throws Exception {
        when(userService.findByTelegramId(999L)).thenReturn(Optional.of(stranger(BotUser.Status.PENDING)));

        bot.consume(textUpdate(999L, "/tasks"));

        verify(reminderService, never()).getActiveInListOrder(any());
        assertEquals("⏳ Your access request is pending.", onlyMessage().getText());
    }

    @Test
    void unknownPerson_shouldRequestAccessAndNotifyAdmin() throws Exception {
        BotUser request = new BotUser(999L, "Anna", "anna_k", BotUser.Status.PENDING);
        request.setId(2L);
        when(userService.requestAccess(999L, "Anna", "anna_k")).thenReturn(Optional.of(request));

        Update update = textUpdate(999L, "/start");
        update.getMessage().setFrom(org.telegram.telegrambots.meta.api.objects.User.builder()
                .id(999L).firstName("Anna").userName("anna_k").isBot(false).build());
        bot.consume(update);

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        assertEquals("999", sent.getAllValues().get(0).getChatId());
        assertEquals("👋 Access request sent. You'll get a message when it's approved.", sent.getAllValues().get(0).getText());
        SendMessage toAdmin = sent.getAllValues().get(1);
        assertEquals(String.valueOf(CHAT_ID), toAdmin.getChatId());
        assertEquals("🆕 Access request: Anna (@anna_k)", toAdmin.getText());
        var keyboard = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) toAdmin.getReplyMarkup();
        assertEquals(List.of("APPROVE_2", "REJECT_2"),
                keyboard.getKeyboard().get(0).stream().map(b -> b.getCallbackData()).toList());
    }

    @Test
    void approveByAdmin_shouldGrantAccess() throws Exception {
        owner.setAdmin(true);
        BotUser approved = new BotUser(999L, "Anna", null, BotUser.Status.ACTIVE);
        approved.setId(2L);
        when(userService.approve(2L)).thenReturn(Optional.of(approved));

        bot.consume(callbackUpdate("APPROVE_2"));

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        assertEquals("999", sent.getAllValues().get(0).getChatId());
        assertEquals("✅ Access granted!", sent.getAllValues().get(0).getText());
        assertEquals("✅ Approved: Anna", sent.getAllValues().get(1).getText());
    }

    @Test
    void approveByNonAdmin_shouldDoNothing() {
        bot.consume(callbackUpdate("APPROVE_2"));

        verify(userService, never()).approve(any());
    }

    @Test
    void usersCommand_shouldBeForAdminsOnly() throws Exception {
        when(userService.getAllUsers()).thenReturn(List.of(owner));

        bot.consume(textUpdate("/users"));
        owner.setAdmin(true);
        bot.consume(textUpdate("/users"));

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        assertEquals("Use buttons below to navigate.", sent.getAllValues().get(0).getText());
        assertEquals("<b>Users</b>\n\n• Owner — ACTIVE, admin", sent.getAllValues().get(1).getText());
    }

    private static BotUser stranger(BotUser.Status status) {
        BotUser user = new BotUser(999L, "Stranger", null, status);
        user.setId(9L);
        return user;
    }

    private SendMessage onlyMessage() throws Exception {
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        return sent.getValue();
    }

    @Test
    void unknownChatButton_shouldBeIgnored() {
        bot.consume(callbackUpdate(999L, "REMOVE_TASK_7"));

        verify(reminderService, never()).deleteById(any(), any());
    }

    @Test
    void startCommand_shouldShowFourButtonKeyboard() throws Exception {
        bot.consume(textUpdate("/start"));

        var keyboard = (org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup) onlyMessage().getReplyMarkup();
        assertEquals(List.of(List.of("📋 Tasks", "💰 Balance"), List.of("➕ New task", "📜 History")),
                keyboard.getKeyboard().stream().map(r -> r.stream().map(b -> b.getText()).toList()).toList());
    }

    @Test
    void newButton_shouldSwitchBottomKeyboardToTaskTypes() throws Exception {
        bot.consume(textUpdate("➕ New task"));

        SendMessage sent = onlyMessage();
        assertEquals("What do you want to add?", sent.getText());
        assertEquals(List.of(
                List.of("📌 Note", "⏰ Reminder"),
                List.of("🔄 Daily", "🔄 Weekly", "🔄 Monthly"),
                List.of("⬅️ Back")), bottomLabels(sent));
    }

    @Test
    void dailyFromBottomKeyboard_shouldAskWithBackAndCreateReminder() throws Exception {
        when(reminderService.createDailyReminder(any(), anyString(), any()))
                .thenAnswer(inv -> new Reminder(inv.getArgument(1), LocalDateTime.of(2026, 12, 1, 8, 0), "DAILY"));

        bot.consume(textUpdate("🔄 Daily"));
        bot.consume(textUpdate("8:00 Vitamins"));

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        assertEquals(List.of(List.of("⬅️ Back")), bottomLabels(sent.getAllValues().get(0)));
        verify(reminderService).createDailyReminder(USER, "Vitamins", java.time.LocalTime.of(8, 0));
        assertEquals(List.of(List.of("📋 Tasks", "💰 Balance"), List.of("➕ New task", "📜 History")),
                bottomLabels(sent.getAllValues().get(1)));
    }

    @Test
    void backWhileTyping_shouldCancelAndShowMainKeyboard() throws Exception {
        bot.consume(textUpdate("📌 Note"));
        bot.consume(textUpdate("⬅️ Back"));
        bot.consume(textUpdate("not a note"));

        verify(reminderService, never()).createNote(any(), anyString());
    }

    @Test
    void expenseFromBottomKeyboard_shouldPickAccountByButtonAndRecord() throws Exception {
        when(financeService.getAllAccounts(USER)).thenReturn(List.of(
                account("USD Cash"), account("USD Card"), account("EUR Cash")));

        bot.consume(textUpdate("➖ Expense"));
        bot.consume(textUpdate("USD Card"));
        bot.consume(textUpdate("12.5 coffee"));

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(3)).execute(sent.capture());
        assertEquals(List.of(List.of("USD Cash", "USD Card"), List.of("EUR Cash"), List.of("⬅️ Back")),
                bottomLabels(sent.getAllValues().get(0)));
        verify(financeService).addTransaction(USER, "USD Card", new java.math.BigDecimal("12.5"), "EXPENSE", "coffee");
    }

    @Test
    void unknownAccountName_shouldRecordNothing() {
        when(financeService.getAllAccounts(USER)).thenReturn(List.of(account("USD Cash")));

        bot.consume(textUpdate("➖ Expense"));
        bot.consume(textUpdate("Bitcoin wallet"));
        bot.consume(textUpdate("12.5 coffee"));

        verify(financeService, never()).addTransaction(any(), anyString(), any(), anyString(), anyString());
    }

    @Test
    void transactionTime_shouldBeShownInWarsawTime() throws Exception {
        com.tsimafei.nexus_core.finance.domain.Transaction tx = new com.tsimafei.nexus_core.finance.domain.Transaction();
        tx.setAccount(account("USD Cash"));
        tx.setAmount(new java.math.BigDecimal("12.50"));
        tx.setType("EXPENSE");
        tx.setComment("coffee");
        // 20:23 UTC is 21:23 in Warsaw in winter
        tx.setCreatedAt(java.time.OffsetDateTime.of(2026, 11, 30, 20, 23, 0, 0, java.time.ZoneOffset.UTC));
        when(financeService.getRecentTransactions(USER)).thenReturn(List.of(tx));

        bot.consume(textUpdate("📜 History"));

        assertTrue(onlyMessage().getText().contains("30.11 21:23"));
    }

    private static com.tsimafei.nexus_core.finance.domain.Account account(String name) {
        com.tsimafei.nexus_core.finance.domain.Account account = new com.tsimafei.nexus_core.finance.domain.Account();
        account.setName(name);
        account.setCurrency(name.substring(0, 3));
        account.setBalance(java.math.BigDecimal.ZERO);
        return account;
    }

    private static List<List<String>> bottomLabels(SendMessage message) {
        var keyboard = (org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup) message.getReplyMarkup();
        return keyboard.getKeyboard().stream().map(r -> r.stream().map(b -> b.getText()).toList()).toList();
    }

    @Test
    void dailyFromMenu_shouldEditMenuIntoPromptAndCreateReminder() throws Exception {
        when(reminderService.createDailyReminder(any(), anyString(), any()))
                .thenAnswer(inv -> new Reminder(inv.getArgument(1), LocalDateTime.of(2026, 12, 1, 8, 0), "DAILY"));

        bot.consume(callbackUpdate("NEW_DAILY"));
        bot.consume(textUpdate("8:00 Vitamins and water"));

        ArgumentCaptor<org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText> edit =
                ArgumentCaptor.forClass(org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText.class);
        verify(telegramClient).execute(edit.capture());
        assertEquals(MENU_MESSAGE_ID, edit.getValue().getMessageId());
        assertTrue(edit.getValue().getText().startsWith("Format: <code>[HH:mm] [Text]</code>"));
        verify(reminderService).createDailyReminder(USER, "Vitamins and water", java.time.LocalTime.of(8, 0));
    }

    @Test
    void dailyWithoutText_shouldBeRejected() {
        bot.consume(callbackUpdate("NEW_DAILY"));
        bot.consume(textUpdate("8:00"));

        verify(reminderService, never()).createDailyReminder(any(), anyString(), any());
    }

    @Test
    void balance_shouldSwitchBottomKeyboardToFinanceActions() throws Exception {
        bot.consume(textUpdate("💰 Balance"));

        assertEquals(List.of(List.of("➕ Income", "➖ Expense"), List.of("🔁 Transfer", "⬅️ Back")),
                bottomLabels(onlyMessage()));
    }

    @Test
    void oldKeyboardLabels_shouldStillWork() throws Exception {
        bot.consume(textUpdate("📝 Tasks & Notes"));

        assertEquals("No active tasks or reminders.", onlyMessage().getText());
    }

    @Test
    void buttonPress_shouldBeAnswered() throws Exception {
        bot.consume(callbackUpdate("CANCEL_TASK_PICK"));

        ArgumentCaptor<AnswerCallbackQuery> answer = ArgumentCaptor.forClass(AnswerCallbackQuery.class);
        verify(telegramClient).execute(answer.capture());
        assertEquals("cb-1", answer.getValue().getCallbackQueryId());
    }

    @Test
    void pickFromTaskList_shouldRemoveWholeTask() {
        bot.consume(callbackUpdate("REMOVE_TASK_7"));

        verify(reminderService).deleteById(USER, 7L);
        verify(reminderService, never()).completeOccurrence(any(), any());
    }

    @Test
    void reminderInThePast_shouldBeRejectedWithMessage() throws Exception {
        bot.consume(textUpdate("⏰ One-time Reminder"));
        bot.consume(textUpdate("01.01.2020 10:00 Too late"));

        verify(reminderService, never()).createOneTimeReminder(any(), anyString(), any(LocalDateTime.class));
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        assertEquals("⚠️ This time has already passed. Operation canceled.", sent.getValue().getText());
    }

    @Test
    void reminderWithDayWord_shouldSplitTimeAndText() {
        when(reminderService.createOneTimeReminder(org.mockito.ArgumentMatchers.eq(USER), anyString(), any(LocalDateTime.class)))
                .thenAnswer(inv -> new Reminder(inv.getArgument(0), inv.getArgument(1), "NONE"));

        bot.consume(textUpdate("⏰ One-time Reminder"));
        bot.consume(textUpdate("завтра 9:00 Gym and sauna"));

        ArgumentCaptor<LocalDateTime> at = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(reminderService).createOneTimeReminder(org.mockito.ArgumentMatchers.eq(USER), org.mockito.ArgumentMatchers.eq("Gym and sauna"), at.capture());
        assertEquals(LocalDateTime.now().toLocalDate().plusDays(1).atTime(9, 0), at.getValue());
    }

    @Test
    void relativeReminder_shouldSplitTimeAndText() {
        when(reminderService.createOneTimeReminder(org.mockito.ArgumentMatchers.eq(USER), anyString(), any(LocalDateTime.class)))
                .thenAnswer(inv -> new Reminder(inv.getArgument(0), inv.getArgument(1), "NONE"));

        bot.consume(textUpdate("⏰ One-time Reminder"));
        bot.consume(textUpdate("30m Take the laundry out"));

        verify(reminderService).createOneTimeReminder(org.mockito.ArgumentMatchers.eq(USER), org.mockito.ArgumentMatchers.eq("Take the laundry out"), any(LocalDateTime.class));
    }

    @Test
    void weeklyReminder_shouldAcceptShortRussianDay() {
        when(reminderService.createWeeklyReminder(org.mockito.ArgumentMatchers.eq(USER), anyString(), any(), any()))
                .thenAnswer(inv -> new Reminder(inv.getArgument(0), LocalDateTime.of(2026, 12, 7, 10, 0), "WEEKLY"));

        bot.consume(textUpdate("🔄 Weekly Reminder"));
        bot.consume(textUpdate("пн 9:30 Team sync"));

        verify(reminderService).createWeeklyReminder(USER, "Team sync", java.time.DayOfWeek.MONDAY, java.time.LocalTime.of(9, 30));
    }

    @Test
    void reminderWithoutText_shouldBeRejected() {
        bot.consume(textUpdate("⏰ One-time Reminder"));
        bot.consume(textUpdate("25.12 10:00"));

        verify(reminderService, never()).createOneTimeReminder(any(), anyString(), any(LocalDateTime.class));
    }

    @Test
    void reminderWithDate_shouldKeepFullText() {
        when(reminderService.createOneTimeReminder(org.mockito.ArgumentMatchers.eq(USER), anyString(), any(LocalDateTime.class)))
                .thenAnswer(inv -> new Reminder(inv.getArgument(0), inv.getArgument(1), "NONE"));

        bot.consume(textUpdate("⏰ One-time Reminder"));
        bot.consume(textUpdate("31.12.2099  23:59  Call  mom"));

        verify(reminderService).createOneTimeReminder(USER, "Call  mom", LocalDateTime.of(2099, 12, 31, 23, 59));
    }

    @Test
    void taskList_shouldShowSectionsAndOneButtonPerTask() throws Exception {
        LocalDateTime at = LocalDateTime.of(2026, 12, 1, 9, 0);
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(
                task(1L, "Milk", null, "NONE"),
                task(2L, "Dentist", at, "NONE"),
                task(3L, "Pills", at, "DAILY")));

        bot.consume(textUpdate("/tasks"));

        SendMessage sent = onlyMessage();
        assertEquals("""
                <b>Active Tasks &amp; Reminders</b>

                📌 <b>Notes:</b>
                • Milk

                ⏰ <b>Upcoming:</b>
                • Dentist — <b>01.12 09:00</b>

                🔄 <b>Recurring:</b>
                • [DAILY] Pills — <b>01.12 09:00</b>""", sent.getText());
        assertEquals(List.of(
                List.of("📌 Milk", "⏰ Dentist · 01.12"),
                List.of("🔄 Pills · daily"),
                List.of("⬅️ Back")), bottomLabels(sent));
    }

    @Test
    void taskButtons_shouldBeUniqueAndShort() throws Exception {
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(
                task(1L, "Gym", null, "NONE"),
                task(2L, "Gym", null, "NONE"),
                task(3L, "A very long note that does not fit on a button", null, "NONE")));

        bot.consume(textUpdate("/tasks"));

        assertEquals(List.of(List.of("📌 Gym", "📌 Gym (2)"), List.of("📌 A very long note that d…"), List.of("⬅️ Back")),
                bottomLabels(onlyMessage()));
    }

    @Test
    void pickingTask_shouldOpenItsCard() throws Exception {
        Reminder dentist = task(2L, "Dentist", LocalDateTime.of(2026, 12, 1, 9, 0), "NONE");
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(dentist));
        when(reminderService.findActive(USER, 2L)).thenReturn(Optional.of(dentist));

        bot.consume(textUpdate("/tasks"));
        bot.consume(textUpdate("⏰ Dentist · 01.12"));

        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient, times(2)).execute(sent.capture());
        SendMessage card = sent.getAllValues().get(1);
        assertEquals("⏰ <b>Dentist</b>\n01.12 09:00", card.getText());
        assertEquals(List.of(List.of("✅ Done", "⏱ Later…"), List.of("🗑 Delete", "📋 Tasks")), bottomLabels(card));
    }

    @Test
    void cardDone_shouldCompleteTheOpenTask() {
        openCard(task(2L, "Dentist", LocalDateTime.of(2026, 12, 1, 9, 0), "NONE"), "⏰ Dentist · 01.12");
        when(reminderService.completeOccurrence(USER, 2L)).thenReturn(Optional.of(task(2L, "Dentist", null, "NONE")));

        bot.consume(textUpdate("✅ Done"));

        verify(reminderService).completeOccurrence(USER, 2L);
    }

    @Test
    void cardDelete_shouldDeleteTheOpenTask() {
        openCard(task(1L, "Milk", null, "NONE"), "📌 Milk");

        bot.consume(textUpdate("🗑 Delete"));

        verify(reminderService).deleteById(USER, 1L);
    }

    @Test
    void recurringCard_shouldOfferDoneForTodayAndStopSeries() throws Exception {
        Reminder pills = task(3L, "Pills", LocalDateTime.of(2026, 12, 1, 9, 0), "DAILY");
        openCard(pills, "🔄 Pills · daily");

        bot.consume(textUpdate("🏁 Stop series"));

        verify(reminderService).finishSeries(USER, 3L);
        verify(reminderService, never()).deleteById(any(), any());
    }

    @Test
    void cardLater_shouldSnoozeTheOpenTask() {
        openCard(task(2L, "Dentist", LocalDateTime.of(2026, 12, 1, 9, 0), "NONE"), "⏰ Dentist · 01.12");

        bot.consume(textUpdate("⏱ Later…"));
        bot.consume(textUpdate("tomorrow 9:00"));

        verify(reminderService).snoozeReminder(USER, 2L, LocalDateTime.now().toLocalDate().plusDays(1).atTime(9, 0));
    }

    @Test
    void taskOfAnotherUser_shouldNotOpen() throws Exception {
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(task(2L, "Dentist", null, "NONE")));
        when(reminderService.findActive(USER, 2L)).thenReturn(Optional.empty());

        bot.consume(textUpdate("/tasks"));
        bot.consume(textUpdate("📌 Dentist"));
        bot.consume(textUpdate("🗑 Delete"));

        verify(reminderService, never()).deleteById(any(), any());
    }

    @Test
    void cardText_shouldDescribeSchedule() {
        Reminder weekly = task(5L, "Team sync", LocalDateTime.of(2026, 12, 7, 9, 30), "WEEKLY");
        weekly.setNagIntervalMinutes(10);
        Reminder monthly = task(6L, "Rent", LocalDateTime.of(2027, 2, 28, 12, 0), "MONTHLY");
        monthly.setRepeatDay(31);
        monthly.setSnoozedUntil(LocalDateTime.of(2026, 12, 1, 18, 0));

        assertEquals("🔄 <b>Team sync</b>\nEvery Monday at 09:30, next 07.12 09:30\n🔁 Repeats every 10 min until done",
                NexusTelegramBot.cardText(weekly));
        assertEquals("🔄 <b>Rent</b>\nMonthly on day 31 at 12:00, next 28.02 12:00\n💤 Snoozed until 01.12 18:00",
                NexusTelegramBot.cardText(monthly));
    }

    private void openCard(Reminder task, String label) {
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(task));
        when(reminderService.findActive(USER, task.getId())).thenReturn(Optional.of(task));
        bot.consume(textUpdate("/tasks"));
        bot.consume(textUpdate(label));
    }

    private static Reminder task(Long id, String text, LocalDateTime at, String interval) {
        Reminder task = new Reminder(text, at, interval);
        task.setId(id);
        task.setUserId(USER);
        return task;
    }

    @Test
    void doneCommand_shouldUseListNumberNotId() throws Exception {
        when(reminderService.getActiveInListOrder(USER))
                .thenReturn(List.of(reminder(40L, "first"), reminder(17L, "second")));

        bot.consume(textUpdate("/done 2"));

        verify(reminderService).deleteById(USER, 17L);
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        assertEquals("✅ Task #2 completed: second", sent.getValue().getText());
    }

    @Test
    void doneCommand_withUnknownNumber_shouldDeleteNothing() throws Exception {
        when(reminderService.getActiveInListOrder(USER)).thenReturn(List.of(reminder(40L, "first")));

        bot.consume(textUpdate("/done 17"));

        verify(reminderService, never()).deleteById(any(), any());
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramClient).execute(sent.capture());
        assertEquals("No task #17 in /tasks.", sent.getValue().getText());
    }

    private static Update callbackUpdate(String data) {
        return callbackUpdate(CHAT_ID, data);
    }

    private static Update callbackUpdate(long chatId, String data) {
        Message message = new Message();
        message.setChat(Chat.builder().id(chatId).type("private").build());
        message.setMessageId(MENU_MESSAGE_ID);

        CallbackQuery query = new CallbackQuery();
        query.setId("cb-1");
        query.setData(data);
        query.setMessage(message);

        Update update = new Update();
        update.setCallbackQuery(query);
        return update;
    }

    private static Reminder reminder(Long id, String text) {
        Reminder reminder = new Reminder(text, LocalDateTime.now().minusMinutes(1), "NONE");
        reminder.setId(id);
        reminder.setUserId(USER);
        return reminder;
    }

    @Test
    void menuButton_whileWaitingForNote_shouldNotSaveIt() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("⬅️ Main Menu"));

        verify(reminderService, never()).createNote(any(), anyString());
    }

    @Test
    void command_whileWaitingForNote_shouldNotSaveIt() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("/tasks"));

        verify(reminderService, never()).createNote(any(), anyString());
    }

    @Test
    void plainText_whileWaitingForNote_shouldSaveIt() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("Buy milk"));

        verify(reminderService).createNote(USER, "Buy milk");
    }

    @Test
    void noteAfterCancelledInput_shouldNotBeTreatedAsNote() {
        bot.consume(textUpdate("📌 Add Note"));
        bot.consume(textUpdate("⬅️ Main Menu"));
        bot.consume(textUpdate("Buy milk"));

        verify(reminderService, never()).createNote(any(), anyString());
    }

    private static Update textUpdate(String text) {
        return textUpdate(CHAT_ID, text);
    }

    private static Update textUpdate(long chatId, String text) {
        Message message = new Message();
        message.setChat(Chat.builder().id(chatId).type("private").build());
        message.setText(text);

        Update update = new Update();
        update.setMessage(message);
        return update;
    }
}
