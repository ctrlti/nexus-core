package com.tsimafei.nexus_core.user;

import com.tsimafei.nexus_core.finance.domain.Account;
import com.tsimafei.nexus_core.finance.domain.Transaction;
import com.tsimafei.nexus_core.finance.service.FinanceService;
import com.tsimafei.nexus_core.finance.service.NbpExchangeRateService;
import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.reminder.repository.ReminderRepository;
import com.tsimafei.nexus_core.reminder.service.ReminderService;
import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.repository.BotUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Two users on the real schema: neither can see or change the other's data
@SpringBootTest
@Transactional
class UserIsolationTest {

    @MockitoBean
    private TelegramBotsLongPollingApplication telegramBotsLongPollingApplication;

    @MockitoBean
    private NbpExchangeRateService exchangeRateService;

    @Autowired
    private FinanceService financeService;

    @Autowired
    private ReminderService reminderService;

    @Autowired
    private ReminderRepository reminderRepository;

    @Autowired
    private BotUserRepository userRepository;

    private Long owner;
    private Long other;

    @BeforeEach
    void setUp() {
        // The owner and the 4 seeded accounts come from the migrations
        owner = userRepository.findByTelegramId(123456789L).orElseThrow().getId();
        other = userRepository.save(new BotUser(555L, "Other", null, BotUser.Status.ACTIVE)).getId();
        financeService.createAccount(other, "USD Cash", "USD", "CASH");
    }

    @Test
    void accounts_shouldBeSeparatePerUserEvenWithSameName() {
        List<String> ownerAccounts = financeService.getAllAccounts(owner).stream().map(Account::getName).toList();
        List<String> otherAccounts = financeService.getAllAccounts(other).stream().map(Account::getName).toList();

        assertEquals(List.of("USD Cash", "USD Card", "EUR Cash", "EUR Card"), ownerAccounts);
        assertEquals(List.of("USD Cash"), otherAccounts);
    }

    @Test
    void transaction_shouldOnlyTouchOwnAccount() {
        financeService.addTransaction(other, "USD Cash", new BigDecimal("50"), "INCOME", "gift");

        BigDecimal ownerUsdCash = financeService.getAllAccounts(owner).stream()
                .filter(a -> a.getName().equals("USD Cash")).findFirst().orElseThrow().getBalance();
        assertEquals(0, ownerUsdCash.compareTo(BigDecimal.ZERO));
        assertTrue(financeService.getRecentTransactions(owner).isEmpty());
        assertEquals(List.of("gift"), financeService.getRecentTransactions(other).stream().map(Transaction::getComment).toList());
    }

    @Test
    void transfer_shouldNotReachOtherUsersAccounts() {
        // "USD Card" exists only for the owner
        assertThrows(IllegalArgumentException.class,
                () -> financeService.transfer(other, "USD Cash", "USD Card", BigDecimal.ONE, ""));
    }

    @Test
    void tasks_shouldBeInvisibleAndUntouchableForOthers() {
        Reminder ownerTask = reminderService.createOneTimeReminder(owner, "owner task", LocalDateTime.now().plusDays(1));
        LocalDateTime originalTime = ownerTask.getRemindAt();

        assertTrue(reminderService.getActiveInListOrder(other).isEmpty());
        assertFalse(reminderService.deleteById(other, ownerTask.getId()));
        assertTrue(reminderService.completeOccurrence(other, ownerTask.getId()).isEmpty());
        reminderService.snoozeReminder(other, ownerTask.getId(), LocalDateTime.now().plusYears(1));
        reminderService.enableNag(other, ownerTask.getId(), 10);

        Reminder reloaded = reminderRepository.findById(ownerTask.getId()).orElseThrow();
        assertTrue(reloaded.isActive());
        assertEquals(originalTime, reloaded.getRemindAt());
        assertEquals(null, reloaded.getNagIntervalMinutes());
        assertEquals(List.of("owner task"),
                reminderService.getActiveInListOrder(owner).stream().map(Reminder::getText).toList());
    }

    @Test
    void dueReminders_shouldSkipUsersWhoAreNotActive() {
        BotUser blocked = userRepository.save(new BotUser(777L, "Blocked", null, BotUser.Status.BLOCKED));
        reminderService.createOneTimeReminder(blocked.getId(), "blocked task", LocalDateTime.now().minusMinutes(1));
        reminderService.createOneTimeReminder(owner, "owner due", LocalDateTime.now().minusMinutes(1));

        List<String> due = reminderService.getDueReminders().stream().map(Reminder::getText).toList();

        assertEquals(List.of("owner due"), due);
    }
}
