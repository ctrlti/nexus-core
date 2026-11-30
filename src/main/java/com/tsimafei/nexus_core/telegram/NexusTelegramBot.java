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
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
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
    private static final java.time.ZoneId ZONE = java.time.ZoneId.of("Europe/Warsaw");

    private static final String BTN_TASKS = "📋 Tasks";
    private static final String BTN_BALANCE = "💰 Balance";
    private static final String BTN_NEW = "➕ New task";
    private static final String BTN_HISTORY = "📜 History";
    private static final String BTN_BACK = "⬅️ Back";
    private static final String BTN_NOTE = "📌 Note";
    private static final String BTN_REMINDER = "⏰ Reminder";
    private static final String BTN_DAILY = "🔄 Daily";
    private static final String BTN_WEEKLY = "🔄 Weekly";
    private static final String BTN_MONTHLY = "🔄 Monthly";
    private static final String BTN_INCOME = "➕ Income";
    private static final String BTN_EXPENSE = "➖ Expense";
    private static final String BTN_TRANSFER = "🔁 Transfer";

    // Task card actions; not menu buttons, so the open card stays selected
    private static final String CARD_DONE = "✅ Done";
    private static final String CARD_DONE_TODAY = "✅ Done for today";
    private static final String CARD_LATER = "⏱ Later…";
    private static final String CARD_DELETE = "🗑 Delete";
    private static final String CARD_STOP = "🏁 Stop series";

    private static final String LATER_PROMPT = "⏱ When? <code>45</code>, <code>18:30</code>, <code>tomorrow 9:00</code>, "
            + "<code>fri 10:00</code>, <code>25.12 14:00</code>";
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd.MM");

    // Reply keyboard labels: the current ones and those of the old keyboards still shown in chats
    private static final Set<String> MENU_BUTTONS = Set.of(
            BTN_TASKS, BTN_BALANCE, BTN_NEW, BTN_HISTORY, BTN_BACK,
            BTN_NOTE, BTN_REMINDER, BTN_DAILY, BTN_WEEKLY, BTN_MONTHLY,
            BTN_INCOME, BTN_EXPENSE, BTN_TRANSFER,
            "➕ New", "💰 Finance", "📝 Tasks & Notes", "⬅️ Main Menu",
            "📊 Balance", "➕ Add Income", "➖ Add Expense",
            "📋 List Tasks", "📌 Add Note",
            "⏰ One-time Reminder", "🔄 Weekly Reminder", "🔄 Monthly Reminder");

    private static final String NOTE_PROMPT = "Enter your note text:";
    private static final String REMINDER_PROMPT = "Format:\n<code>[HH:mm] [Text]</code> (today/tomorrow)\n<code>[dd.MM] [HH:mm] [Text]</code> (specific date)\n\nExamples:\n<code>19:30 Call doctor</code>\n<code>25.08 14:00 Visit dentist</code>";
    private static final String DAILY_PROMPT = "Format: <code>[HH:mm] [Text]</code>\nExample: <code>08:00 Vitamins</code>";
    private static final String WEEKLY_PROMPT = "Format: <code>[Day] [HH:mm] [Text]</code>\nExample: <code>monday 10:00 Team sync</code>";
    private static final String MONTHLY_PROMPT = "Format: <code>[Day] [HH:mm] [Text]</code>\nExample: <code>15 12:00 Pay rent</code>";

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
    // Task list buttons shown to each chat: label -> task id
    private final Map<String, Map<String, Long>> taskButtons = new ConcurrentHashMap<>();
    private final Map<String, Long> openTasks = new ConcurrentHashMap<>();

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

    @Value("${nexus.telegram.register-commands:true}")
    private boolean registerCommands;

    // The "/" menu next to the input field
    @EventListener(ApplicationReadyEvent.class)
    public void registerCommands() {
        if (!registerCommands) {
            return;
        }
        try {
            telegramClient.execute(SetMyCommands.builder().commands(List.of(
                    new BotCommand("start", "Main menu"),
                    new BotCommand("tasks", "Tasks and reminders"),
                    new BotCommand("balance", "Accounts and balance"),
                    new BotCommand("new", "Add a task or reminder"),
                    new BotCommand("history", "History"))).build());
        } catch (TelegramApiException e) {
            log.warn("Failed to register bot commands", e);
        }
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
            sendMessage(userChat, "✅ Access granted!", mainKeyboard(), null);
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
        taskButtons.remove(chatId);
        openTasks.remove(chatId);
    }

    private void handleCommand(String chatId, String text) {
        switch (text) {
            case "/start", "/help", "⬅️ Main Menu", BTN_BACK ->
                    sendMessage(chatId, "Choose an action below.", mainKeyboard(), null);
            case BTN_TASKS, "/tasks", "📋 List Tasks", "📝 Tasks & Notes" ->
                    sendActiveTasks(chatId);
            case BTN_BALANCE, "/balance", "📊 Balance", "💰 Finance" ->
                    sendBalance(chatId);
            case BTN_HISTORY, "/history" ->
                    sendHistory(chatId);
            case BTN_NEW, "➕ New", "/new" ->
                    sendMessage(chatId, "What do you want to add?", newKeyboard(), null);
            case BTN_NOTE -> startInput(chatId, null, "NOTE", NOTE_PROMPT);
            case BTN_REMINDER -> startInput(chatId, null, "REMINDER", REMINDER_PROMPT);
            case BTN_DAILY -> startInput(chatId, null, "DAILY_REMINDER", DAILY_PROMPT);
            case BTN_WEEKLY -> startInput(chatId, null, "WEEKLY_REMINDER", WEEKLY_PROMPT);
            case BTN_MONTHLY -> startInput(chatId, null, "MONTHLY_REMINDER", MONTHLY_PROMPT);
            case BTN_INCOME -> askAccount(chatId, "INCOME");
            case BTN_EXPENSE -> askAccount(chatId, "EXPENSE");
            case BTN_TRANSFER -> showTransferSourceSelection(chatId, null);

            // Buttons of the old keyboards
            case "➕ Add Income" -> askAccount(chatId, "INCOME");
            case "➖ Add Expense" -> askAccount(chatId, "EXPENSE");
            case "📌 Add Note" -> startInput(chatId, null, "NOTE", NOTE_PROMPT);
            case "⏰ One-time Reminder" -> startInput(chatId, null, "REMINDER", REMINDER_PROMPT);
            case "🔄 Weekly Reminder" -> startInput(chatId, null, "WEEKLY_REMINDER", WEEKLY_PROMPT);
            case "🔄 Monthly Reminder" -> startInput(chatId, null, "MONTHLY_REMINDER", MONTHLY_PROMPT);

            case "/users" -> {
                if (isAdmin()) {
                    sendUsers(chatId);
                } else {
                    sendMessage(chatId, "Use buttons below to navigate.", mainKeyboard(), null);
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
                    sendMessage(chatId, "Use buttons below to navigate.", mainKeyboard(), null);
        }
    }

    // Inline menu of earlier messages; the menu itself is now the bottom keyboard
    private void handleNewChoice(String chatId, Integer messageId, String choice) {
        switch (choice) {
            case "NEW_NOTE" -> startInput(chatId, messageId, "NOTE", NOTE_PROMPT);
            case "NEW_REMINDER" -> startInput(chatId, messageId, "REMINDER", REMINDER_PROMPT);
            case "NEW_DAILY" -> startInput(chatId, messageId, "DAILY_REMINDER", DAILY_PROMPT);
            case "NEW_WEEKLY" -> startInput(chatId, messageId, "WEEKLY_REMINDER", WEEKLY_PROMPT);
            case "NEW_MONTHLY" -> startInput(chatId, messageId, "MONTHLY_REMINDER", MONTHLY_PROMPT);
            case "NEW_EXPENSE" -> showAccountSelection(chatId, "EXPENSE", messageId);
            case "NEW_INCOME" -> showAccountSelection(chatId, "INCOME", messageId);
            case "NEW_TRANSFER" -> showTransferSourceSelection(chatId, messageId);
            default -> log.warn("Unknown menu choice {}", choice);
        }
    }

    private void startInput(String chatId, Integer editMessageId, String state, String prompt) {
        clearPendingInput(chatId);
        userStates.put(chatId, state);
        if (editMessageId == null) {
            sendMessage(chatId, prompt, backKeyboard(), null);
        } else {
            show(chatId, editMessageId, prompt, null);
        }
    }

    // Accounts as bottom buttons; the answer arrives as text
    private void askAccount(String chatId, String type) {
        List<Account> accounts = financeService.getAllAccounts(userId());
        if (accounts.isEmpty()) {
            sendMessage(chatId, "No accounts found.", mainKeyboard(), null);
            return;
        }
        clearPendingInput(chatId);
        userStates.put(chatId, "PICK_ACCOUNT_" + type);
        sendMessage(chatId, "Select account for <b>" + type + "</b>:", accountsKeyboard(accounts), null);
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
        Integer messageId = query.getMessage().getMessageId();
        String data = query.getData();

        if (data.startsWith("NEW_")) {
            handleNewChoice(chatId, messageId, data);
            return;
        }
        if ("ADD_INCOME".equals(data) || "ADD_EXPENSE".equals(data)) {
            // From the balance screen: keep the balance, ask in a new message
            showAccountSelection(chatId, data.substring(4), null);
            return;
        }

        if (data.startsWith("APPROVE_") || data.startsWith("REJECT_")) {
            handleApproval(chatId, data);
            return;
        }

        if (data.startsWith("ACC_INC_")) {
            String accountName = data.replace("ACC_INC_", "");
            selectedAccounts.put(chatId, accountName);
            userStates.put(chatId, "AMOUNT_INCOME");
            show(chatId, messageId, String.format("Account: <b>%s</b>\nEnter amount and comment:\nExample: <code>100 Salary</code>", esc(accountName)), null);
        } else if (data.startsWith("ACC_EXP_")) {
            String accountName = data.replace("ACC_EXP_", "");
            selectedAccounts.put(chatId, accountName);
            userStates.put(chatId, "AMOUNT_EXPENSE");
            show(chatId, messageId, String.format("Account: <b>%s</b>\nEnter amount and comment:\nExample: <code>25 Coffee and lunch</code>", esc(accountName)), null);
        } else if ("START_TRANSFER".equals(data)) {
            showTransferSourceSelection(chatId, null);
        } else if (data.startsWith("TR_SRC_")) {
            String sourceAccount = data.replace("TR_SRC_", "");
            selectedAccounts.put(chatId, sourceAccount);
            showTransferTargetSelection(chatId, sourceAccount, messageId);
        } else if (data.startsWith("TR_TGT_")) {
            String targetAccount = data.replace("TR_TGT_", "");
            targetTransferAccounts.put(chatId, targetAccount);
            userStates.put(chatId, "TRANSFER_AMOUNT");
            show(chatId, messageId, String.format("Transfer from <b>%s</b> to <b>%s</b>.\nEnter amount and optional note:\nExample: <code>100</code> or <code>100 ATM withdrawal</code>",
                    esc(selectedAccounts.get(chatId)), esc(targetAccount)), null);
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
                sendMessage(chatId, "📌 Note saved!", mainKeyboard(), null);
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
                        reminder.getRemindAt().format(DATE_FORMATTER)), mainKeyboard(), null);
            } else if ("PICK_TASK".equals(state)) {
                Long taskId = Optional.ofNullable(taskButtons.remove(chatId)).map(buttons -> buttons.get(text)).orElse(null);
                Optional<Reminder> task = taskId == null ? Optional.empty() : reminderService.findActive(userId(), taskId);
                if (task.isPresent()) {
                    showTaskCard(chatId, task.get());
                } else {
                    handleCommand(chatId, text);
                }
            } else if ("TASK_CARD".equals(state)) {
                handleCardAction(chatId, openTasks.remove(chatId), text);
            } else if ("PICK_ACCOUNT_INCOME".equals(state) || "PICK_ACCOUNT_EXPENSE".equals(state)) {
                boolean income = "PICK_ACCOUNT_INCOME".equals(state);
                Account account = financeService.getAllAccounts(userId()).stream()
                        .filter(a -> a.getName().equals(text.trim()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Unknown account: " + text));
                selectedAccounts.put(chatId, account.getName());
                userStates.put(chatId, income ? "AMOUNT_INCOME" : "AMOUNT_EXPENSE");
                String example = income ? "100 Salary" : "25 Coffee and lunch";
                sendMessage(chatId, String.format("Account: <b>%s</b>\nEnter amount and comment:\nExample: <code>%s</code>",
                        esc(account.getName()), example), backKeyboard(), null);
            } else if ("DAILY_REMINDER".equals(state)) {
                String[] parts = text.trim().split("\\s+", 2);
                LocalTime time = ReminderTimeParser.parseTime(parts[0]);
                if (parts.length < 2 || parts[1].isBlank()) {
                    throw new IllegalArgumentException("Reminder text is missing");
                }
                Reminder reminder = reminderService.createDailyReminder(userId(), parts[1].trim(), time);
                sendMessage(chatId, String.format("🔄 Daily reminder set for <b>%s</b>!",
                        reminder.getRemindAt().format(TIME_FORMATTER)), mainKeyboard(), null);
            } else if ("MONTHLY_REMINDER".equals(state)) {
                String[] parts = text.split(" ", 3);
                int day = Integer.parseInt(parts[0]);
                LocalTime time = ReminderTimeParser.parseTime(parts[1]);
                String task = parts[2];
                Reminder reminder = reminderService.createMonthlyReminder(userId(), task, day, time);
                sendMessage(chatId, String.format("🔄 Monthly task set for day <b>%d</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), mainKeyboard(), null);
            } else if ("WEEKLY_REMINDER".equals(state)) {
                String[] parts = text.split(" ", 3);
                java.time.DayOfWeek day = ReminderTimeParser.parseDayOfWeek(parts[0]).orElseThrow();
                LocalTime time = ReminderTimeParser.parseTime(parts[1]);
                String task = parts[2];
                Reminder reminder = reminderService.createWeeklyReminder(userId(), task, day, time);
                sendMessage(chatId, String.format("🔄 Weekly reminder set for <b>%s</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), mainKeyboard(), null);
            } else if ("AMOUNT_INCOME".equals(state) || "AMOUNT_EXPENSE".equals(state)) {
                String accountName = selectedAccounts.remove(chatId);
                String type = "AMOUNT_INCOME".equals(state) ? "INCOME" : "EXPENSE";

                String[] parts = text.split(" ", 2);
                BigDecimal amount = new BigDecimal(parts[0]);
                String comment = parts.length > 1 ? parts[1] : "";

                financeService.addTransaction(userId(), accountName, amount, type, comment);
                String sign = "INCOME".equals(type) ? "➕" : "➖";
                sendMessage(chatId, String.format("%s <b>%.2f</b> recorded on <b>%s</b>!", sign, amount, esc(accountName)), mainKeyboard(), null);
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
                sendMessage(chatId, String.format("🔁 Nag mode enabled! Bot will remind every <b>%d</b> minutes until marked done.", minutes), mainKeyboard(), null);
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
            sendMessage(chatId, "⚠️ This time has already passed. Operation canceled.", mainKeyboard(), null);
        } catch (Exception e) {
            sendMessage(chatId, "⚠️ Invalid format. Operation canceled.", mainKeyboard(), null);
        }
    }

    private void showAccountSelection(String chatId, String operationType, Integer editMessageId) {
        List<Account> accounts = financeService.getAllAccounts(userId());
        if (accounts.isEmpty()) {
            sendMessage(chatId, "No accounts found.", mainKeyboard(), null);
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
        show(chatId, editMessageId, "Select account for <b>" + operationType + "</b>:", markup);
    }

    private void showTransferSourceSelection(String chatId, Integer editMessageId) {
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
        show(chatId, editMessageId, "Select source account <b>(FROM)</b>:", markup);
    }

    private void showTransferTargetSelection(String chatId, String sourceAccountName, Integer editMessageId) {
        Account source = financeService.getAllAccounts(userId()).stream()
                .filter(a -> a.getName().equalsIgnoreCase(sourceAccountName))
                .findFirst()
                .orElse(null);

        if (source == null) {
            sendMessage(chatId, "⚠️ Source account not found.", mainKeyboard(), null);
            return;
        }

        List<Account> targetAccounts = financeService.getAllAccounts(userId()).stream()
                .filter(a -> a.getCurrency().equalsIgnoreCase(source.getCurrency()))
                .filter(a -> !a.getName().equalsIgnoreCase(source.getName()))
                .toList();

        if (targetAccounts.isEmpty()) {
            sendMessage(chatId, "⚠️ No other accounts found with currency <b>" + esc(source.getCurrency()) + "</b>.", mainKeyboard(), null);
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
        show(chatId, editMessageId, String.format("Selected FROM: <b>%s</b>\nSelect target account <b>(TO)</b>:", esc(source.getName())), markup);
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

        sendMessage(chatId, sb.toString(), balanceKeyboard(), null);
    }

    private void sendHistory(String chatId) {
        List<Transaction> transactions = financeService.getRecentTransactions(userId());

        if (transactions.isEmpty()) {
            sendMessage(chatId, "No transactions found yet.", mainKeyboard(), null);
            return;
        }

        StringBuilder sb = new StringBuilder("<b>Recent Transactions (Last 10):</b>\n\n");
        for (Transaction tx : transactions) {
            String sign = "INCOME".equalsIgnoreCase(tx.getType()) ? "➕" : "➖";
            // The driver returns UTC; show the time the user lives in
            String date = tx.getCreatedAt() != null
                    ? tx.getCreatedAt().atZoneSameInstant(ZONE).format(DATE_FORMATTER)
                    : "recently";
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

        sendMessage(chatId, sb.toString(), mainKeyboard(), null);
    }

    private void sendActiveTasks(String chatId) {
        List<Reminder> tasks = reminderService.getActiveInListOrder(userId());
        if (tasks.isEmpty()) {
            sendMessage(chatId, "No active tasks or reminders.", mainKeyboard(), null);
            return;
        }

        StringBuilder sb = new StringBuilder("<b>Active Tasks &amp; Reminders</b>\n");
        String section = null;

        for (Reminder task : tasks) {

            String taskSection = task.getRemindAt() == null ? "📌 <b>Notes:</b>"
                    : task.isRecurring() ? "🔄 <b>Recurring:</b>" : "⏰ <b>Upcoming:</b>";
            if (!taskSection.equals(section)) {
                section = taskSection;
                sb.append("\n").append(section).append("\n");
            }

            if (task.getRemindAt() == null) {
                sb.append(String.format("• %s\n", esc(task.getText())));
            } else if (task.isRecurring()) {
                sb.append(String.format("• [%s] %s — <b>%s</b>\n",
                        task.getRepeatInterval(), esc(task.getText()),
                        task.getRemindAt().format(DATE_FORMATTER)));
            } else {
                sb.append(String.format("• %s — <b>%s</b>\n",
                        esc(task.getText()), task.getRemindAt().format(DATE_FORMATTER)));
            }
        }

        // One bottom button per task; pressing it opens the task card
        Map<String, Long> buttons = new java.util.LinkedHashMap<>();
        for (Reminder task : tasks) {
            String label = taskLabel(task);
            String unique = label;
            for (int n = 2; buttons.containsKey(unique); n++) {
                unique = label + " (" + n + ")";
            }
            buttons.put(unique, task.getId());
        }
        clearPendingInput(chatId);
        taskButtons.put(chatId, buttons);
        userStates.put(chatId, "PICK_TASK");

        List<List<String>> rows = new ArrayList<>();
        List<String> labels = new ArrayList<>(buttons.keySet());
        for (int i = 0; i < labels.size(); i += 2) {
            rows.add(labels.subList(i, Math.min(i + 2, labels.size())));
        }
        rows.add(List.of(BTN_BACK));
        sendMessage(chatId, sb.toString().trim(), keyboard(rows), null);
    }

    private static String taskLabel(Reminder task) {
        String text = task.getText().replaceAll("\\s+", " ").trim();
        if (text.length() > 24) {
            text = text.substring(0, 23) + "…";
        }
        if (task.getRemindAt() == null) {
            return "📌 " + text;
        }
        if (!task.isRecurring()) {
            return "⏰ " + text + " · " + task.getRemindAt().format(DAY_MONTH);
        }
        return "🔄 " + text + " · " + task.getRepeatInterval().toLowerCase();
    }

    private void showTaskCard(String chatId, Reminder task) {
        clearPendingInput(chatId);
        userStates.put(chatId, "TASK_CARD");
        openTasks.put(chatId, task.getId());

        List<List<String>> rows;
        if (task.getRemindAt() == null) {
            rows = List.of(List.of(CARD_DONE, CARD_DELETE), List.of(BTN_TASKS));
        } else if (task.isRecurring()) {
            rows = List.of(List.of(CARD_DONE_TODAY, CARD_LATER), List.of(CARD_STOP, BTN_TASKS));
        } else {
            rows = List.of(List.of(CARD_DONE, CARD_LATER), List.of(CARD_DELETE, BTN_TASKS));
        }
        sendMessage(chatId, cardText(task), keyboard(rows), null);
    }

    static String cardText(Reminder task) {
        if (task.getRemindAt() == null) {
            return "📌 <b>" + esc(task.getText()) + "</b>";
        }
        StringBuilder sb = new StringBuilder();
        String time = task.getRemindAt().format(TIME_FORMATTER);
        if (!task.isRecurring()) {
            sb.append("⏰ <b>").append(esc(task.getText())).append("</b>\n")
                    .append(task.getRemindAt().format(DATE_FORMATTER));
        } else {
            String schedule = switch (task.getRepeatInterval().toUpperCase()) {
                case "DAILY" -> "Daily at " + time;
                case "WEEKLY" -> "Every " + task.getRemindAt().getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + " at " + time;
                default -> "Monthly on day " + (task.getRepeatDay() != null ? task.getRepeatDay() : task.getRemindAt().getDayOfMonth()) + " at " + time;
            };
            sb.append("🔄 <b>").append(esc(task.getText())).append("</b>\n")
                    .append(schedule).append(", next ").append(task.getRemindAt().format(DATE_FORMATTER));
        }
        if (task.getSnoozedUntil() != null) {
            sb.append("\n💤 Snoozed until ").append(task.getSnoozedUntil().format(DATE_FORMATTER));
        }
        if (task.getNagIntervalMinutes() != null && task.getNagIntervalMinutes() > 0) {
            sb.append("\n🔁 Repeats every ").append(task.getNagIntervalMinutes()).append(" min until done");
        }
        return sb.toString();
    }

    private void handleCardAction(String chatId, Long taskId, String action) {
        switch (action) {
            case CARD_DONE, CARD_DONE_TODAY -> reminderService.completeOccurrence(userId(), taskId).ifPresent(task -> {
                if (task.isRecurring()) {
                    sendMessage(chatId, String.format("✅ Done for now. Next: <b>%s</b>",
                            task.getRemindAt().format(DATE_FORMATTER)), null, null);
                } else {
                    sendMessage(chatId, "✅ Task completed!", null, null);
                }
                sendActiveTasks(chatId);
            });
            case CARD_DELETE -> {
                reminderService.deleteById(userId(), taskId);
                sendMessage(chatId, "🗑 Task deleted.", null, null);
                sendActiveTasks(chatId);
            }
            case CARD_STOP -> {
                reminderService.finishSeries(userId(), taskId);
                sendMessage(chatId, "🏁 Series stopped.", null, null);
                sendActiveTasks(chatId);
            }
            case CARD_LATER -> {
                pendingSnoozeTasks.put(chatId, taskId);
                userStates.put(chatId, "CUSTOM_SNOOZE");
                sendMessage(chatId, LATER_PROMPT, backKeyboard(), null);
            }
            default -> handleCommand(chatId, action);
        }
    }

    private void showCompleteTaskSelection(String chatId) {
        List<Reminder> orderedTasks = reminderService.getActiveInListOrder(userId());
        if (orderedTasks.isEmpty()) {
            sendMessage(chatId, "No active tasks to complete.", mainKeyboard(), null);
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
                sendMessage(chatId, "⚠️ Invalid amount format. Example: <code>/transfer USD Cash -&gt; USD Card 10</code>", mainKeyboard(), null);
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

        sendMessage(chatId, "⚠️ Format error. Examples:\n<code>/transfer USD Cash -&gt; USD Card 10</code>\n<code>/transfer USD Cash USD Card 10</code>", mainKeyboard(), null);
    }

    private void executeTransfer(String chatId, String from, String to, BigDecimal amount, String note) {
        try {
            financeService.transfer(userId(), from, to, amount, note);
            sendMessage(chatId, String.format("🔄 Transferred <b>%.2f</b> from <b>%s</b> to <b>%s</b>.", amount, esc(from), esc(to)), mainKeyboard(), null);
        } catch (IllegalArgumentException ex) {
            sendMessage(chatId, "⚠️ " + esc(ex.getMessage()), mainKeyboard(), null);
        }
    }

    private void handleDeleteReminder(String chatId, String text) {
        int number;
        try {
            number = Integer.parseInt(text.trim().split("\\s+")[1]);
        } catch (Exception e) {
            sendMessage(chatId, "Usage: <code>/done N</code> or <code>/delete N</code>, N is the number in /tasks", mainKeyboard(), null);
            return;
        }

        // N is the number shown in the task list, not the database id
        List<Reminder> tasks = reminderService.getActiveInListOrder(userId());
        if (number < 1 || number > tasks.size()) {
            sendMessage(chatId, String.format("No task #%d in /tasks.", number), mainKeyboard(), null);
            return;
        }

        Reminder task = tasks.get(number - 1);
        reminderService.deleteById(userId(), task.getId());
        sendMessage(chatId, String.format("✅ Task #%d completed: %s", number, esc(task.getText())), mainKeyboard(), null);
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
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), mainKeyboard(), null);
            } else if ("daily".equals(frequency)) {
                LocalTime time = ReminderTimeParser.parseTime(parts[2]);
                String taskText = text.substring(text.indexOf(parts[2]) + parts[2].length()).trim();
                Reminder reminder = reminderService.createDailyReminder(userId(), taskText, time);
                sendMessage(chatId, String.format("🔄 Daily reminder set for <b>%s</b>!",
                        reminder.getRemindAt().format(TIME_FORMATTER)), mainKeyboard(), null);
            } else if ("monthly".equals(frequency)) {
                int day = Integer.parseInt(parts[2]);
                LocalTime time = ReminderTimeParser.parseTime(parts[3]);
                String taskText = text.substring(text.indexOf(parts[3]) + parts[3].length()).trim();
                Reminder reminder = reminderService.createMonthlyReminder(userId(), taskText, day, time);
                sendMessage(chatId, String.format("🔄 Monthly reminder set for day <b>%d</b> at <b>%s</b>!",
                        day, reminder.getRemindAt().format(TIME_FORMATTER)), mainKeyboard(), null);
            } else {
                throw new IllegalArgumentException("Unknown frequency: " + frequency);
            }
        } catch (Exception e) {
            sendMessage(chatId, "Format error. Examples:\n<code>/repeat weekly monday 10:00 Team meeting</code>\n<code>/repeat daily 09:00 Workout</code>\n<code>/repeat monthly 15 12:00 Rent</code>", mainKeyboard(), null);
        }
    }

    private void handleSnoozeCallback(String chatId, String data) {
        String[] parts = data.split("_");
        Long taskId = Long.parseLong(parts[2]);

        // "Later…": minutes, a time, a day or a date
        if ("CUSTOM".equals(parts[1])) {
            pendingSnoozeTasks.put(chatId, taskId);
            userStates.put(chatId, "CUSTOM_SNOOZE");
            sendMessage(chatId, LATER_PROMPT, null, null);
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

    // Always visible under the input field; everything else lives in inline buttons
    private static ReplyKeyboardMarkup mainKeyboard() {
        return keyboard(List.of(
                List.of(BTN_TASKS, BTN_BALANCE),
                List.of(BTN_NEW, BTN_HISTORY)));
    }

    private static ReplyKeyboardMarkup keyboard(List<List<String>> rows) {
        List<KeyboardRow> keyboardRows = new ArrayList<>();
        for (List<String> labels : rows) {
            KeyboardRow row = new KeyboardRow();
            labels.forEach(row::add);
            keyboardRows.add(row);
        }
        return ReplyKeyboardMarkup.builder().keyboard(keyboardRows).resizeKeyboard(true).build();
    }

    private static ReplyKeyboardMarkup newKeyboard() {
        return keyboard(List.of(
                List.of(BTN_NOTE, BTN_REMINDER),
                List.of(BTN_DAILY, BTN_WEEKLY, BTN_MONTHLY),
                List.of(BTN_BACK)));
    }

    private static ReplyKeyboardMarkup balanceKeyboard() {
        return keyboard(List.of(
                List.of(BTN_INCOME, BTN_EXPENSE),
                List.of(BTN_TRANSFER, BTN_BACK)));
    }

    // While the bot waits for typed input
    private static ReplyKeyboardMarkup backKeyboard() {
        return keyboard(List.of(List.of(BTN_BACK)));
    }

    private static ReplyKeyboardMarkup accountsKeyboard(List<Account> accounts) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < accounts.size(); i += 2) {
            rows.add(accounts.subList(i, Math.min(i + 2, accounts.size())).stream().map(Account::getName).toList());
        }
        rows.add(List.of(BTN_BACK));
        return keyboard(rows);
    }

    private static InlineKeyboardButton button(String text, String data) {
        return InlineKeyboardButton.builder().text(text).callbackData(data).build();
    }

    private static InlineKeyboardRow row(InlineKeyboardButton... buttons) {
        InlineKeyboardRow row = new InlineKeyboardRow();
        row.addAll(List.of(buttons));
        return row;
    }

    // Edits the message the pressed button belongs to, or sends a new one when there is none
    private void show(String chatId, Integer editMessageId, String text, InlineKeyboardMarkup markup) {
        if (editMessageId == null) {
            sendMessage(chatId, text, null, markup);
            return;
        }
        try {
            telegramClient.execute(EditMessageText.builder()
                    .chatId(chatId)
                    .messageId(editMessageId)
                    .text(text)
                    .parseMode("HTML")
                    .replyMarkup(markup)
                    .build());
        } catch (TelegramApiException e) {
            log.error("Failed to edit telegram message", e);
        }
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