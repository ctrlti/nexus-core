package com.tsimafei.nexus_core.telegram;

import com.tsimafei.nexus_core.finance.domain.Account;
import com.tsimafei.nexus_core.finance.domain.Transaction;
import com.tsimafei.nexus_core.finance.service.FinanceService;
import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.reminder.service.ReminderService;
import com.tsimafei.nexus_core.reminder.service.ReminderTimeParser;
import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class NexusTelegramBot implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {

    private static final Logger log = LoggerFactory.getLogger(NexusTelegramBot.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM HH:mm");
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    // Reply keyboard labels, see build*Keyboard()
    private static final Set<String> MENU_BUTTONS = Set.of(
            "💰 Finance", "📝 Tasks & Notes", "⬅️ Main Menu",
            "📊 Balance", "📜 History", "➕ Add Income", "➖ Add Expense",
            "📋 List Tasks", "📌 Add Note",
            "⏰ One-time Reminder", "🔄 Weekly Reminder", "🔄 Monthly Reminder");

    private final TelegramClient telegramClient;
    private final FinanceService financeService;
    private final ReminderService reminderService;
    private final UserService userService;
    private final String botToken;

    // User of the update being handled; updates are handled one at a time on the polling thread
    private final ThreadLocal<BotUser> currentUser = new ThreadLocal<>();

    private final Map<String, String> userStates = new ConcurrentHashMap<>();
    private final Map<String, String> selectedAccounts = new ConcurrentHashMap<>();
    private final Map<String, String> targetTransferAccounts = new ConcurrentHashMap<>();
    private final Map<String, Long> pendingSnoozeTasks = new ConcurrentHashMap<>();
    private final Map<String, Long> pendingNagTasks = new ConcurrentHashMap<>();

    @Autowired
    public NexusTelegramBot(
            @Value("${nexus.telegram.bot-token}") String botToken,
            FinanceService financeService,
            ReminderService reminderService,
            UserService userService) {
        this(botToken, financeService, reminderService, userService, new OkHttpTelegramClient(botToken));
    }

    NexusTelegramBot(String botToken, FinanceService financeService, ReminderService reminderService,
                     UserService userService, TelegramClient telegramClient) {
        this.botToken = botToken;
        this.financeService = financeService;
        this.reminderService = reminderService;
        this.userService = userService;
        this.telegramClient = telegramClient;
    }

    private Long userId() {
        BotUser user = currentUser.get();
        if (user == null) {
            throw new IllegalStateException("No user for this update");
        }
        return user.getId();
    }

    private boolean isAdmin() {
        BotUser user = currentUser.get();
        return user != null && user.isAdmin();
    }

    @Override
    public String getBotToken() {
        return botToken;
    }

    @Override
    public LongPollingUpdateConsumer getUpdatesConsumer() {
        return this;
    }

    @Scheduled(fixedRate = 30000)
    public void checkAndSendReminders() {
        List<Reminder> dueReminders = reminderService.getDueReminders();
        for (Reminder reminder : dueReminders) {
            String text = String.format("🔔 <b>Reminder:</b>\n\n%s", esc(reminder.getText()));
            InlineKeyboardMarkup snoozeMarkup = buildSnoozeKeyboard(reminder.getId());
            // Not sent: keep it due, the next run retries
            String chatId = userService.findById(reminder.getUserId())
                    .map(user -> user.getTelegramId().toString())
                    .orElse(null);
            if (chatId != null && sendMessage(chatId, text, null, snoozeMarkup)) {
                reminderService.processTriggeredReminder(reminder);
            }
        }
    }

    @Override
    public void consume(Update update) {
        // The polling library drops exceptions silently, so log them here
        try {
            handleUpdate(update);
        } catch (Exception e) {
            log.error("Failed to handle update {}", update.getUpdateId(), e);
        }
    }

    private void handleUpdate(Update update) {
        if (update.hasCallbackQuery()) {
            CallbackQuery query = update.getCallbackQuery();
            answerCallback(query);
            activeUser(query.getMessage().getChatId()).ifPresent(user -> runAs(user, () -> handleCallbackQuery(query)));
            return;
        }

        if (!update.hasMessage() || !update.getMessage().hasText()) {
            return;
        }

        String chatId = update.getMessage().getChatId().toString();
        Optional<BotUser> user = userService.findByTelegramId(update.getMessage().getChatId());
        if (user.isEmpty()) {
            handleAccessRequest(update.getMessage());
            return;
        }
        switch (user.get().getStatus()) {
            case PENDING -> sendMessage(chatId, "⏳ Your access request is pending.", null, null);
            case BLOCKED -> sendMessage(chatId, "Access denied.", null, null);
            case ACTIVE -> {
                if (update.getMessage().getFrom() != null) {
                    userService.updateProfile(user.get(), update.getMessage().getFrom().getFirstName(),
                            update.getMessage().getFrom().getUserName());
                }
                String messageText = update.getMessage().getText().trim();
                runAs(user.get(), () -> handleText(chatId, messageText));
            }
        }
    }

    // First message from someone unknown: store a pending request and ask the admins
    private void handleAccessRequest(Message message) {
        String firstName = message.getFrom() != null ? message.getFrom().getFirstName() : null;
        String username = message.getFrom() != null ? message.getFrom().getUserName() : null;
        userService.requestAccess(message.getChatId(), firstName, username).ifPresent(request -> {
            sendMessage(message.getChatId().toString(),
                    "👋 Access request sent. You'll get a message when it's approved.", null, null);

            InlineKeyboardRow row = new InlineKeyboardRow();
            row.add(InlineKeyboardButton.builder().text("✅ Approve").callbackData("APPROVE_" + request.getId()).build());
            row.add(InlineKeyboardButton.builder().text("❌ Reject").callbackData("REJECT_" + request.getId()).build());
            InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(List.of(row)).build();
            for (BotUser admin : userService.getAdmins()) {
                sendMessage(admin.getTelegramId().toString(),
                        "🆕 Access request: " + describe(request), null, markup);
            }
        });
    }

    private static String describe(BotUser user) {
        String name = user.getFirstName() != null ? esc(user.getFirstName()) : "no name";
        return user.getUsername() != null ? name + " (@" + esc(user.getUsername()) + ")" : name;
    }

    private void handleApproval(String chatId, String data) {
        if (!isAdmin()) {
            return;
        }
        boolean approve = data.startsWith("APPROVE_");
        Long requestId = Long.parseLong(data.substring(data.indexOf('_') + 1));
        Optional<BotUser> changed = approve ? userService.approve(requestId) : userService.reject(requestId);
        if (changed.isEmpty()) {
            sendMessage(chatId, "This request was already handled.", null, null);
            return;
        }
        BotUser user = changed.get();
        String userChat = user.getTelegramId().toString();
        if (approve) {
            sendMessage(userChat, "✅ Access granted!", buildMainMenuKeyboard(), null);
            sendMessage(chatId, "✅ Approved: " + describe(user), null, null);
        } else {
            sendMessage(userChat, "Access denied.", null, null);
            sendMessage(chatId, "❌ Rejected: " + describe(user), null, null);
        }
    }

    private void sendUsers(String chatId) {
        StringBuilder sb = new StringBuilder("<b>Users</b>\n");
        for (BotUser user : userService.getAllUsers()) {
            sb.append(String.format("\n• %s — %s%s", describe(user), user.getStatus(), user.isAdmin() ? ", admin" : ""));
        }
        sendMessage(chatId, sb.toString(), null, null);
    }

    private Optional<BotUser> activeUser(long chatId) {
        return userService.findByTelegramId(chatId).filter(BotUser::isActive);
    }

    private void runAs(BotUser user, Runnable action) {
        currentUser.set(user);
        try {
            action.run();
        } finally {
            currentUser.remove();
        }
    }

    private void handleText(String chatId, String messageText) {

        // A menu button or command cancels any pending input
        if (isMenuInput(messageText)) {
            clearPendingInput(chatId);
        } else if (userStates.containsKey(chatId)) {
            handleAwaitingInput(chatId, messageText);
            return;
        }

        handleCommand(chatId, messageText);
    }

    private static boolean isMenuInput(String text) {
        return text.startsWith("/") || MENU_BUTTONS.contains(text);
    }

    private void clearPendingInput(String chatId) {
        userStates.remove(chatId);
        selectedAccounts.remove(chatId);
        targetTransferAccounts.remove(chatId);
        pendingSnoozeTasks.remove(chatId);
        pendingNagTasks.remove(chatId);
    }

    private void handleCommand(String chatId, String text) {
        switch (text) {
            case "/start", "/help", "⬅️ Main Menu" ->
                    sendMessage(chatId, "Select category:", buildMainMenuKeyboard(), null);

            // --- FINANCE NAVIGATION ---
            case "💰 Finance" ->
                    sendMessage(chatId, "<b>Finance Menu</b>", buildFinanceKeyboard(), null);
            case "📊 Balance", "/balance" ->
                    sendBalance(chatId);
            case "📜 History", "/history" ->
                    sendHistory(chatId);
            case "➕ Add Income" ->
                    showAccountSelection(chatId, "INCOME");
            case "➖ Add Expense" ->
                    showAccountSelection(chatId, "EXPENSE");

            // --- TASKS NAVIGATION ---
            case "📝 Tasks & Notes" ->
                    sendMessage(chatId, "<b>Tasks &amp; Notes Menu</b>", buildTasksKeyboard(), null);
            case "📋 List Tasks", "/tasks" ->
                    sendActiveTasks(chatId);
            case "📌 Add Note" -> {
                userStates.put(chatId, "NOTE");
                sendMessage(chatId, "Enter your note text:", null, null);
            }
            case "⏰ One-time Reminder" -> {
                userStates.put(chatId, "REMINDER");
                sendMessage(chatId, "Format:\n<code>[HH:mm] [Text]</code> (today/tomorrow)\n<code>[dd.MM] [HH:mm] [Text]</code> (specific date)\n\nExamples:\n<code>19:30 Call doctor</code>\n<code>25.08 14:00 Visit dentist</code>", null, null);
            }
            case "🔄 Weekly Reminder" -> {
                userStates.put(chatId, "WEEKLY_REMINDER");
                sendMessage(chatId, "Format: <code>[Day] [HH:mm] [Text]</code>\nExample: <code>monday 10:00 Team sync</code>", null, null);
            }
            case "🔄 Monthly Reminder" -> {
                userStates.put(chatId, "MONTHLY_REMINDER");
                sendMessage(chatId, "Format: <code>[Day] [HH:mm] [Text]</code>\nExample: <code>15 12:00 Pay rent</code>", null, null);
            }

            case "/users" -> {
                if (isAdmin()) {
                    sendUsers(chatId);
                } else {
                    sendMessage(chatId, "Use buttons below to navigate.", buildMainMenuKeyboard(), null);
                }
            }

            // --- COMMAND PREFIXES ---
            case String s when s.startsWith("/transfer") ->
                    handleTransferCommand(chatId, text);
            case String s when s.startsWith("/repeat ") ->
                    handleRepeatCommand(chatId, text);
            case String s when s.startsWith("/done ") || s.startsWith("/delete ") ->
                    handleDeleteReminder(chatId, text);

            default ->
                    sendMessage(chatId, "Use buttons below to navigate.", buildMainMenuKeyboard(), null);
        }
    }

    // Stops the loading spinner on the pressed button
    private void answerCallback(CallbackQuery query) {
        try {
            telegramClient.execute(AnswerCallbackQuery.builder().callbackQueryId(query.getId()).build());
        } catch (TelegramApiException e) {
            log.warn("Failed to answer callback query", e);
        }
    }

    private void handleCallbackQuery(CallbackQuery query) {
        String chatId = query.getMessage().getChatId().toString();
        String data = query.getData();

        if (data.startsWith("APPROVE_") || data.startsWith("REJECT_")) {
            handleApproval(chatId, data);
            return;
        }

        if (data.startsWith("ACC_INC_")) {
            String accountName = data.replace("ACC_INC_", "");
            selectedAccounts.put(chatId, accountName);
            userStates.put(chatId, "AMOUNT_INCOME");
            sendMessage(chatId, String.format("Account: <b>%s</b>\nEnter amount and comment:\nExample: <code>100 Salary</code>", esc(accountName)), null, null);
        } else if (data.startsWith("ACC_EXP_")) {
            String accountName = data.replace("ACC_EXP_", "");
            selectedAccounts.put(chatId, accountName);
            userStates.put(chatId, "AMOUNT_EXPENSE");
            sendMessage(chatId, String.format("Account: <b>%s</b>\nEnter amount and comment:\nExample: <code>25 Coffee and lunch</code>", esc(accountName)), null, null);
        } else if ("START_TRANSFER".equals(data)) {
            showTransferSourceSelection(chatId);
        } else if (data.startsWith("TR_SRC_")) {
            String sourceAccount = data.replace("TR_SRC_", "");
            selectedAccounts.put(chatId, sourceAccount);
            showTransferTargetSelection(chatId, sourceAccount);
        } else if (data.startsWith("TR_TGT_")) {
            String targetAccount = data.replace("TR_TGT_", "");
            targetTransferAccounts.put(chatId, targetAccount);
            userStates.put(chatId, "TRANSFER_AMOUNT");
            sendMessage(chatId, String.format("Transfer from <b>%s</b> to <b>%s</b>.\nEnter amount and optional note:\nExample: <code>100</code> or <code>100 ATM withdrawal</code>",
                    esc(selectedAccounts.get(chatId)), esc(targetAccount)), null, null);
        } else if ("SHOW_TASKS_TO_COMPLETE".equals(data)) {
            // Show task numbers to pick for completion
            showCompleteTaskSelection(chatId);
        } else if ("CANCEL_TASK_PICK".equals(data)) {
            // Return back to main task list
            sendActiveTasks(chatId);
        } else if (data.startsWith("REMOVE_TASK_")) {
            // From the task list: completes the task, a recurring one with its whole series
            Long taskId = Long.parseLong(data.replace("REMOVE_TASK_", ""));
            reminderService.deleteById(userId(), taskId);
            sendMessage(chatId, "✅ Task completed!", null, null);
            sendActiveTasks(chatId);
        } else if (data.startsWith("DONE_TASK_")) {
            // From a notification: a recurring reminder only closes this occurrence
            Long taskId = Long.parseLong(data.replace("DONE_TASK_", ""));
            reminderService.completeOccurrence(userId(), taskId).ifPresent(task -> {
                if (task.isRecurring()) {
                    sendMessage(chatId, String.format("✅ Done for now. Next: <b>%s</b>",
                            task.getRemindAt().format(DATE_FORMATTER)), null, null);
                } else {
                    sendMessage(chatId, "✅ Task completed!", null, null);
                    sendActiveTasks(chatId);
                }
            });
        } else if (data.startsWith("SNOOZE_")) {
            handleSnoozeCallback(chatId, data);
        } else if (data.startsWith("NAG_")) {
            String[] parts = data.split("_");
            int minutes = Integer.parseInt(parts[1]);
            reminderService.enableNag(userId(), Long.parseLong(parts[2]), minutes);
            sendMessage(chatId, String.format("🔁 Nag mode enabled! Bot will remind every <b>%d</b> minutes until marked done.", minutes), null, null);
        } else if (data.startsWith("START_NAG_")) {
            // Button of notifications sent before "Later…" replaced it
            Long taskId = Long.parseLong(data.replace("START_NAG_", ""));
            pendingNagTasks.put(chatId, taskId);
            userStates.put(chatId, "SET_NAG_MINUTES");
            sendMessage(chatId, "Enter interval in minutes to nag until marked done:\nExample: <code>15</code> or <code>30</code>", null, null);
        }
    }

    private void handleAwaitingInput(String chatId, String text) {
        String state = userStates.remove(chatId);

        try {
            if ("NOTE".equals(state)) {
                reminderService.createNote(userId(), text);
                sendMessage(chatId, "📌 Note saved!", buildTasksKeyboard(), null);
            } else if ("REMINDER".equals(state)) {
                // "[dd.MM[.yyyy]] HH:mm text": the date part is optional
                String firstToken = text.trim().split("\\s+", 2)[0];
                int timeTokens = ReminderTimeParser.whenTokenCount(firstToken);
                String[] split = text.trim().split("\\s+", timeTokens + 1);
                if (split.length <= timeTokens || split[timeTokens].isBlank()) {
                    throw new IllegalArgumentException("Reminder text is missing");
                }
                String when = String.join(" ", Arrays.copyOf(split, timeTokens));
                LocalDateTime remindAt = ReminderTimeParser.parse(when, LocalDateTime.now());
                String task = split[timeTokens].trim();

                Reminder reminder = reminderService.createOneTimeReminder(userId(), task, remindAt);
                sendMessage(chatId, String.format("⏰ Reminder set for <b>%s</b>!",
                        reminder.getRemindAt().format(DATE_FORMATTER)), buildTasksKeyboard(), null);
            } else if ("MONTHLY_REMINDER".equals(state)) {
                String[] parts = text.split(" ", 3);
                int day = Integer.parseInt(parts[0]);
                LocalTime time = ReminderTimeParser.parseTime(parts[1]);
                String task = parts[2];
                Reminder reminder = reminderService.createMonthlyReminder(userId(), task, day, time);
                sendMessage(chatId, String.format("🔄 Monthly task set for day <b>%d</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), buildTasksKeyboard(), null);
            } else if ("WEEKLY_REMINDER".equals(state)) {
                String[] parts = text.split(" ", 3);
                java.time.DayOfWeek day = ReminderTimeParser.parseDayOfWeek(parts[0]).orElseThrow();
                LocalTime time = ReminderTimeParser.parseTime(parts[1]);
                String task = parts[2];
                Reminder reminder = reminderService.createWeeklyReminder(userId(), task, day, time);
                sendMessage(chatId, String.format("🔄 Weekly reminder set for <b>%s</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), buildTasksKeyboard(), null);
            } else if ("AMOUNT_INCOME".equals(state) || "AMOUNT_EXPENSE".equals(state)) {
                String accountName = selectedAccounts.remove(chatId);
                String type = "AMOUNT_INCOME".equals(state) ? "INCOME" : "EXPENSE";

                String[] parts = text.split(" ", 2);
                BigDecimal amount = new BigDecimal(parts[0]);
                String comment = parts.length > 1 ? parts[1] : "";

                financeService.addTransaction(userId(), accountName, amount, type, comment);
                String sign = "INCOME".equals(type) ? "➕" : "➖";
                sendMessage(chatId, String.format("%s <b>%.2f</b> recorded on <b>%s</b>!", sign, amount, esc(accountName)), buildFinanceKeyboard(), null);
            } else if ("TRANSFER_AMOUNT".equals(state)) {
                String from = selectedAccounts.remove(chatId);
                String to = targetTransferAccounts.remove(chatId);

                String[] parts = text.split("\\s+", 2);
                BigDecimal amount = new BigDecimal(parts[0]);
                String note = parts.length > 1 ? parts[1] : "";

                executeTransfer(chatId, from, to, amount, note);
            } else if ("SET_NAG_MINUTES".equals(state)) {
                Long taskId = pendingNagTasks.remove(chatId);
                int minutes = Integer.parseInt(text.trim());
                if (minutes <= 0) {
                    throw new IllegalArgumentException("Interval must be positive");
                }
                reminderService.setNagMode(userId(), taskId, minutes);
                sendMessage(chatId, String.format("🔁 Nag mode enabled! Bot will remind every <b>%d</b> minutes until marked done.", minutes), buildTasksKeyboard(), null);
            } else if ("CUSTOM_SNOOZE".equals(state)) {
                Long taskId = pendingSnoozeTasks.remove(chatId);
                String trimmed = text.trim();
                LocalDateTime newTime;
                String readableTime;

                // Check if user entered relative minutes (e.g. 45)
                if (trimmed.matches("^\\d+$")) {
                    int minutes = Integer.parseInt(trimmed);
                    if (minutes <= 0) {
                        throw new IllegalArgumentException("Minutes must be positive");
                    }
                    newTime = LocalDateTime.now().plusMinutes(minutes);
                    readableTime = String.format("+%dm (%s)", minutes, newTime.format(TIME_FORMATTER));
                } else {
                    // Parse exact time or date (e.g. 18:30 or 25.09 14:00)
                    newTime = ReminderTimeParser.parse(trimmed, LocalDateTime.now());
                    readableTime = newTime.format(DATE_FORMATTER);
                }

                reminderService.snoozeReminder(userId(), taskId, newTime);
                sendMessage(chatId, String.format("💤 Reminder snoozed until <b>%s</b>.", readableTime), null,
                        buildRepeatKeyboard(taskId));
            }

        } catch (ReminderTimeParser.PastTimeException e) {
            sendMessage(chatId, "⚠️ This time has already passed. Operation canceled.", buildMainMenuKeyboard(), null);
        } catch (Exception e) {
            sendMessage(chatId, "⚠️ Invalid format. Operation canceled.", buildMainMenuKeyboard(), null);
        }
    }

    private void showAccountSelection(String chatId, String operationType) {
        List<Account> accounts = financeService.getAllAccounts(userId());
        if (accounts.isEmpty()) {
            sendMessage(chatId, "No accounts found.", buildFinanceKeyboard(), null);
            return;
        }

        List<InlineKeyboardRow> rows = new ArrayList<>();
        String prefix = "INCOME".equals(operationType) ? "ACC_INC_" : "ACC_EXP_";

        for (Account acc : accounts) {
            InlineKeyboardButton btn = InlineKeyboardButton.builder()
                    .text(String.format("%s (%s)", acc.getName(), acc.getCurrency()))
                    .callbackData(prefix + acc.getName())
                    .build();
            InlineKeyboardRow row = new InlineKeyboardRow();
            row.add(btn);
            rows.add(row);
        }

        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(rows).build();
        sendMessage(chatId, "Select account for <b>" + operationType + "</b>:", null, markup);
    }

    private void showTransferSourceSelection(String chatId) {
        List<Account> accounts = financeService.getAllAccounts(userId());
        List<InlineKeyboardRow> rows = new ArrayList<>();

        for (Account acc : accounts) {
            InlineKeyboardButton btn = InlineKeyboardButton.builder()
                    .text(String.format("%s (%s)", acc.getName(), acc.getCurrency()))
                    .callbackData("TR_SRC_" + acc.getName())
                    .build();
            InlineKeyboardRow row = new InlineKeyboardRow();
            row.add(btn);
            rows.add(row);
        }

        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(rows).build();
        sendMessage(chatId, "Select source account <b>(FROM)</b>:", null, markup);
    }

    private void showTransferTargetSelection(String chatId, String sourceAccountName) {
        Account source = financeService.getAllAccounts(userId()).stream()
                .filter(a -> a.getName().equalsIgnoreCase(sourceAccountName))
                .findFirst()
                .orElse(null);

        if (source == null) {
            sendMessage(chatId, "⚠️ Source account not found.", buildFinanceKeyboard(), null);
            return;
        }

        List<Account> targetAccounts = financeService.getAllAccounts(userId()).stream()
                .filter(a -> a.getCurrency().equalsIgnoreCase(source.getCurrency()))
                .filter(a -> !a.getName().equalsIgnoreCase(source.getName()))
                .toList();

        if (targetAccounts.isEmpty()) {
            sendMessage(chatId, "⚠️ No other accounts found with currency <b>" + esc(source.getCurrency()) + "</b>.", buildFinanceKeyboard(), null);
            return;
        }

        List<InlineKeyboardRow> rows = new ArrayList<>();
        for (Account acc : targetAccounts) {
            InlineKeyboardButton btn = InlineKeyboardButton.builder()
                    .text(String.format("%s (%s)", acc.getName(), acc.getCurrency()))
                    .callbackData("TR_TGT_" + acc.getName())
                    .build();
            InlineKeyboardRow row = new InlineKeyboardRow();
            row.add(btn);
            rows.add(row);
        }

        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(rows).build();
        sendMessage(chatId, String.format("Selected FROM: <b>%s</b>\nSelect target account <b>(TO)</b>:", esc(source.getName())), null, markup);
    }

    private void sendBalance(String chatId) {
        List<Account> accounts = financeService.getAllAccounts(userId());
        BigDecimal totalPln = financeService.getTotalInPln(userId());

        StringBuilder sb = new StringBuilder("<b>Accounts Overview:</b>\n\n");
        for (Account account : accounts) {
            sb.append(String.format("• %s: <b>%.2f %s</b>\n",
                    esc(account.getName()), account.getBalance(), esc(account.getCurrency())));
        }

        sb.append(String.format("\n<b>Total in PLN:</b> ~%.2f PLN", totalPln));

        InlineKeyboardButton transferBtn = InlineKeyboardButton.builder()
                .text("🔄 Transfer between accounts")
                .callbackData("START_TRANSFER")
                .build();
        InlineKeyboardRow row = new InlineKeyboardRow();
        row.add(transferBtn);
        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(List.of(row)).build();

        // Pass null for ReplyKeyboard so InlineKeyboard is rendered attached to the message
        sendMessage(chatId, sb.toString(), null, markup);
    }

    private void sendHistory(String chatId) {
        List<Transaction> transactions = financeService.getRecentTransactions(userId());

        if (transactions.isEmpty()) {
            sendMessage(chatId, "No transactions found yet.", buildFinanceKeyboard(), null);
            return;
        }

        StringBuilder sb = new StringBuilder("<b>Recent Transactions (Last 10):</b>\n\n");
        for (Transaction tx : transactions) {
            String sign = "INCOME".equalsIgnoreCase(tx.getType()) ? "➕" : "➖";
            String date = tx.getCreatedAt() != null ? tx.getCreatedAt().format(DATE_FORMATTER) : "recently";
            String comment = (tx.getComment() != null && !tx.getComment().isBlank()) ? (" — " + esc(tx.getComment())) : "";

            sb.append(String.format("%s <b>%.2f %s</b> (%s)%s\n<i>%s [%s]</i>\n\n",
                    sign,
                    tx.getAmount(),
                    esc(tx.getAccount().getCurrency()),
                    esc(tx.getAccount().getName()),
                    comment,
                    date,
                    tx.getType()));
        }

        sendMessage(chatId, sb.toString(), buildFinanceKeyboard(), null);
    }

    private void sendActiveTasks(String chatId) {
        List<Reminder> tasks = reminderService.getActiveInListOrder(userId());
        if (tasks.isEmpty()) {
            sendMessage(chatId, "No active tasks or reminders.", buildTasksKeyboard(), null);
            return;
        }

        StringBuilder sb = new StringBuilder("<b>Active Tasks &amp; Reminders</b>\n");
        String section = null;

        for (int i = 0; i < tasks.size(); i++) {
            Reminder task = tasks.get(i);
            int number = i + 1;

            String taskSection = task.getRemindAt() == null ? "📌 <b>Notes:</b>"
                    : task.isRecurring() ? "🔄 <b>Recurring:</b>" : "⏰ <b>Upcoming:</b>";
            if (!taskSection.equals(section)) {
                section = taskSection;
                sb.append("\n").append(section).append("\n");
            }

            if (task.getRemindAt() == null) {
                sb.append(String.format("• #%d %s\n", number, esc(task.getText())));
            } else if (task.isRecurring()) {
                sb.append(String.format("• #%d [%s] %s — <b>%s</b>\n",
                        number, task.getRepeatInterval(), esc(task.getText()),
                        task.getRemindAt().format(DATE_FORMATTER)));
            } else {
                sb.append(String.format("• #%d %s — <b>%s</b>\n",
                        number, esc(task.getText()), task.getRemindAt().format(DATE_FORMATTER)));
            }
        }

        InlineKeyboardButton completeBtn = InlineKeyboardButton.builder()
                .text("✅ Complete Task")
                .callbackData("SHOW_TASKS_TO_COMPLETE")
                .build();

        InlineKeyboardRow row = new InlineKeyboardRow();
        row.add(completeBtn);

        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(List.of(row)).build();
        sendMessage(chatId, sb.toString().trim(), null, markup);
    }

    private void showCompleteTaskSelection(String chatId) {
        List<Reminder> orderedTasks = reminderService.getActiveInListOrder(userId());
        if (orderedTasks.isEmpty()) {
            sendMessage(chatId, "No active tasks to complete.", buildTasksKeyboard(), null);
            return;
        }

        List<InlineKeyboardRow> rows = new ArrayList<>();
        InlineKeyboardRow currentRow = new InlineKeyboardRow();

        for (int i = 0; i < orderedTasks.size(); i++) {
            Reminder task = orderedTasks.get(i);
            int displayIndex = i + 1;

            InlineKeyboardButton btn = InlineKeyboardButton.builder()
                    .text("#" + displayIndex)
                    .callbackData("REMOVE_TASK_" + task.getId())
                    .build();

            currentRow.add(btn);

            if (currentRow.size() == 4 || i == orderedTasks.size() - 1) {
                rows.add(currentRow);
                currentRow = new InlineKeyboardRow();
            }
        }

        InlineKeyboardButton cancelBtn = InlineKeyboardButton.builder()
                .text("❌ Cancel")
                .callbackData("CANCEL_TASK_PICK")
                .build();
        InlineKeyboardRow cancelRow = new InlineKeyboardRow();
        cancelRow.add(cancelBtn);
        rows.add(cancelRow);

        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder().keyboard(rows).build();
        sendMessage(chatId, "Pick task number to mark as done:", null, markup);
    }

    private void handleTransferCommand(String chatId, String text) {
        String raw = text.replaceFirst("/transfer", "").trim();

        if (raw.contains("->")) {
            String[] splitArrow = raw.split("->", 2);
            String fromAccount = splitArrow[0].trim();
            String rightSide = splitArrow[1].trim();

            String[] tokens = rightSide.split("\\s+");
            int amountIdx = -1;

            for (int i = 0; i < tokens.length; i++) {
                if (tokens[i].matches("^\\d+(\\.\\d+)?$")) {
                    amountIdx = i;
                    break;
                }
            }

            if (amountIdx == -1) {
                sendMessage(chatId, "⚠️ Invalid amount format. Example: <code>/transfer USD Cash -&gt; USD Card 10</code>", buildFinanceKeyboard(), null);
                return;
            }

            StringBuilder toAccBuilder = new StringBuilder();
            for (int i = 0; i < amountIdx; i++) {
                if (i > 0) toAccBuilder.append(" ");
                toAccBuilder.append(tokens[i]);
            }
            String toAccount = toAccBuilder.toString().trim();

            BigDecimal amount = new BigDecimal(tokens[amountIdx]);
            StringBuilder noteBuilder = new StringBuilder();
            for (int i = amountIdx + 1; i < tokens.length; i++) {
                if (!noteBuilder.isEmpty()) noteBuilder.append(" ");
                noteBuilder.append(tokens[i]);
            }
            String note = noteBuilder.toString();

            executeTransfer(chatId, fromAccount, toAccount, amount, note);
            return;
        }

        List<Account> allAccounts = financeService.getAllAccounts(userId());
        Account matchedFrom = allAccounts.stream()
                .filter(a -> raw.toLowerCase().startsWith(a.getName().toLowerCase()))
                .findFirst()
                .orElse(null);

        if (matchedFrom != null) {
            String rest = raw.substring(matchedFrom.getName().length()).trim();
            Account matchedTo = allAccounts.stream()
                    .filter(a -> rest.toLowerCase().startsWith(a.getName().toLowerCase()))
                    .findFirst()
                    .orElse(null);

            if (matchedTo != null) {
                String afterAccounts = rest.substring(matchedTo.getName().length()).trim();
                String[] amountAndNote = afterAccounts.split("\\s+", 2);
                try {
                    BigDecimal amount = new BigDecimal(amountAndNote[0]);
                    String note = amountAndNote.length > 1 ? amountAndNote[1] : "";
                    executeTransfer(chatId, matchedFrom.getName(), matchedTo.getName(), amount, note);
                    return;
                } catch (Exception ignored) {
                }
            }
        }

        sendMessage(chatId, "⚠️ Format error. Examples:\n<code>/transfer USD Cash -&gt; USD Card 10</code>\n<code>/transfer USD Cash USD Card 10</code>", buildFinanceKeyboard(), null);
    }

    private void executeTransfer(String chatId, String from, String to, BigDecimal amount, String note) {
        try {
            financeService.transfer(userId(), from, to, amount, note);
            sendMessage(chatId, String.format("🔄 Transferred <b>%.2f</b> from <b>%s</b> to <b>%s</b>.", amount, esc(from), esc(to)), buildFinanceKeyboard(), null);
        } catch (IllegalArgumentException ex) {
            sendMessage(chatId, "⚠️ " + esc(ex.getMessage()), buildFinanceKeyboard(), null);
        }
    }

    private void handleDeleteReminder(String chatId, String text) {
        int number;
        try {
            number = Integer.parseInt(text.trim().split("\\s+")[1]);
        } catch (Exception e) {
            sendMessage(chatId, "Usage: <code>/done N</code> or <code>/delete N</code>, N is the number in /tasks", buildTasksKeyboard(), null);
            return;
        }

        // N is the number shown in the task list, not the database id
        List<Reminder> tasks = reminderService.getActiveInListOrder(userId());
        if (number < 1 || number > tasks.size()) {
            sendMessage(chatId, String.format("No task #%d in /tasks.", number), buildTasksKeyboard(), null);
            return;
        }

        Reminder task = tasks.get(number - 1);
        reminderService.deleteById(userId(), task.getId());
        sendMessage(chatId, String.format("✅ Task #%d completed: %s", number, esc(task.getText())), buildTasksKeyboard(), null);
    }

    private void handleRepeatCommand(String chatId, String text) {
        try {
            String[] parts = text.split(" ");
            String frequency = parts[1].toLowerCase();

            if ("weekly".equals(frequency)) {
                java.time.DayOfWeek day = ReminderTimeParser.parseDayOfWeek(parts[2]).orElseThrow();
                LocalTime time = ReminderTimeParser.parseTime(parts[3]);
                String taskText = text.substring(text.indexOf(parts[3]) + parts[3].length()).trim();

                Reminder reminder = reminderService.createWeeklyReminder(userId(), taskText, day, time);
                sendMessage(chatId, String.format("🔄 Weekly reminder set for <b>%s</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), buildTasksKeyboard(), null);
            } else if ("daily".equals(frequency)) {
                LocalTime time = ReminderTimeParser.parseTime(parts[2]);
                String taskText = text.substring(text.indexOf(parts[2]) + parts[2].length()).trim();
                Reminder reminder = reminderService.createDailyReminder(userId(), taskText, time);
                sendMessage(chatId, String.format("🔄 Daily reminder set for <b>%s</b>!",
                        reminder.getRemindAt().format(TIME_FORMATTER)), buildTasksKeyboard(), null);
            } else if ("monthly".equals(frequency)) {
                int day = Integer.parseInt(parts[2]);
                LocalTime time = ReminderTimeParser.parseTime(parts[3]);
                String taskText = text.substring(text.indexOf(parts[3]) + parts[3].length()).trim();
                Reminder reminder = reminderService.createMonthlyReminder(userId(), taskText, day, time);
                sendMessage(chatId, String.format("🔄 Monthly reminder set for day <b>%d</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), buildTasksKeyboard(), null);
            } else {
                throw new IllegalArgumentException("Unknown frequency: " + frequency);
            }
        } catch (Exception e) {
            sendMessage(chatId, "Format error. Examples:\n<code>/repeat weekly monday 10:00 Team meeting</code>\n<code>/repeat daily 09:00 Workout</code>\n<code>/repeat monthly 15 12:00 Rent</code>", buildTasksKeyboard(), null);
        }
    }

    private void handleSnoozeCallback(String chatId, String data) {
        String[] parts = data.split("_");
        Long taskId = Long.parseLong(parts[2]);

        // "Later…": minutes, a time, a day or a date
        if ("CUSTOM".equals(parts[1])) {
            pendingSnoozeTasks.put(chatId, taskId);
            userStates.put(chatId, "CUSTOM_SNOOZE");
            sendMessage(chatId, "⏱ When? <code>45</code>, <code>18:30</code>, <code>tomorrow 9:00</code>, "
                    + "<code>fri 10:00</code>, <code>25.12 14:00</code>", null, null);
            return;
        }

        LocalDateTime newTime;
        String readableTime;

        if ("TOMORROW".equals(parts[1])) {
            newTime = LocalDate.now().plusDays(1).atTime(9, 0);
            readableTime = "tomorrow at 09:00";
        } else {
            int minutes = Integer.parseInt(parts[1]);
            newTime = LocalDateTime.now().plusMinutes(minutes);
            readableTime = String.format("+%dm (%s)", minutes, newTime.format(TIME_FORMATTER));
        }

        reminderService.snoozeReminder(userId(), taskId, newTime);
        sendMessage(chatId, String.format("💤 Reminder snoozed until <b>%s</b>.", readableTime), null, null);
    }

    // Offered after "Later…": keep repeating from the snoozed time until Done
    private InlineKeyboardMarkup buildRepeatKeyboard(Long taskId) {
        return InlineKeyboardMarkup.builder().keyboard(List.of(
                repeatRow("🔁 Repeat every 10m", 10, taskId),
                repeatRow("🔁 Repeat every 30m", 30, taskId),
                repeatRow("🔁 Repeat every 1h", 60, taskId))).build();
    }

    private static InlineKeyboardRow repeatRow(String label, int minutes, Long taskId) {
        InlineKeyboardRow row = new InlineKeyboardRow();
        row.add(InlineKeyboardButton.builder()
                .text(label)
                .callbackData(String.format("NAG_%d_%d", minutes, taskId))
                .build());
        return row;
    }

    private InlineKeyboardMarkup buildSnoozeKeyboard(Long taskId) {
        InlineKeyboardButton btn15m = InlineKeyboardButton.builder()
                .text("⏰ +15m")
                .callbackData(String.format("SNOOZE_15_%d", taskId))
                .build();

        InlineKeyboardButton btn1h = InlineKeyboardButton.builder()
                .text("⏰ +1h")
                .callbackData(String.format("SNOOZE_60_%d", taskId))
                .build();

        InlineKeyboardButton btn3h = InlineKeyboardButton.builder()
                .text("⏰ +3h")
                .callbackData(String.format("SNOOZE_180_%d", taskId))
                .build();

        InlineKeyboardButton btnTomorrow = InlineKeyboardButton.builder()
                .text("📅 Tomorrow 09:00")
                .callbackData(String.format("SNOOZE_TOMORROW_%d", taskId))
                .build();

        InlineKeyboardButton btnLater = InlineKeyboardButton.builder()
                .text("⏱ Later…")
                .callbackData(String.format("SNOOZE_CUSTOM_%d", taskId))
                .build();

        InlineKeyboardButton btnDone = InlineKeyboardButton.builder()
                .text("✅ Done")
                .callbackData("DONE_TASK_" + taskId)
                .build();

        InlineKeyboardRow row1 = new InlineKeyboardRow();
        row1.add(btn15m);
        row1.add(btn1h);
        row1.add(btn3h);

        InlineKeyboardRow row2 = new InlineKeyboardRow();
        row2.add(btnTomorrow);
        row2.add(btnLater);

        InlineKeyboardRow row3 = new InlineKeyboardRow();
        row3.add(btnDone);

        List<InlineKeyboardRow> rows = new ArrayList<>();
        rows.add(row1);
        rows.add(row2);
        rows.add(row3);

        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }

    private ReplyKeyboardMarkup buildMainMenuKeyboard() {
        KeyboardRow row1 = new KeyboardRow();
        row1.add("💰 Finance");
        row1.add("📝 Tasks & Notes");

        List<KeyboardRow> keyboard = new ArrayList<>();
        keyboard.add(row1);

        return ReplyKeyboardMarkup.builder()
                .keyboard(keyboard)
                .resizeKeyboard(true)
                .build();
    }

    private ReplyKeyboardMarkup buildFinanceKeyboard() {
        KeyboardRow row1 = new KeyboardRow();
        row1.add("📊 Balance");
        row1.add("📜 History");

        KeyboardRow row2 = new KeyboardRow();
        row2.add("➕ Add Income");
        row2.add("➖ Add Expense");

        KeyboardRow row3 = new KeyboardRow();
        row3.add("⬅️ Main Menu");

        List<KeyboardRow> keyboard = new ArrayList<>();
        keyboard.add(row1);
        keyboard.add(row2);
        keyboard.add(row3);

        return ReplyKeyboardMarkup.builder()
                .keyboard(keyboard)
                .resizeKeyboard(true)
                .build();
    }

    private ReplyKeyboardMarkup buildTasksKeyboard() {
        KeyboardRow row1 = new KeyboardRow();
        row1.add("📋 List Tasks");
        row1.add("📌 Add Note");

        KeyboardRow row2 = new KeyboardRow();
        row2.add("⏰ One-time Reminder");
        row2.add("🔄 Weekly Reminder");
        row2.add("🔄 Monthly Reminder");

        KeyboardRow row3 = new KeyboardRow();
        row3.add("⬅️ Main Menu");

        List<KeyboardRow> keyboard = new ArrayList<>();
        keyboard.add(row1);
        keyboard.add(row2);
        keyboard.add(row3);

        return ReplyKeyboardMarkup.builder()
                .keyboard(keyboard)
                .resizeKeyboard(true)
                .build();
    }

    // Messages use HTML parse mode, so user text must be escaped
    static String esc(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private boolean sendMessage(String chatId, String text, ReplyKeyboardMarkup replyMarkup, InlineKeyboardMarkup inlineMarkup) {
        SendMessage.SendMessageBuilder builder = SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .parseMode("HTML");

        if (replyMarkup != null) {
            builder.replyMarkup(replyMarkup);
        } else if (inlineMarkup != null) {
            builder.replyMarkup(inlineMarkup);
        }

        try {
            telegramClient.execute(builder.build());
            return true;
        } catch (TelegramApiException e) {
            log.error("Failed to send telegram message", e);
            return false;
        }
    }
}