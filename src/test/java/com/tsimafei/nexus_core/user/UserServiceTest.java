package com.tsimafei.nexus_core.user;

import com.tsimafei.nexus_core.finance.domain.Account;
import com.tsimafei.nexus_core.finance.service.FinanceService;
import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Transactional
class UserServiceTest {

    @MockitoBean
    private TelegramBotsLongPollingApplication telegramBotsLongPollingApplication;

    @Autowired
    private UserService userService;

    @Autowired
    private FinanceService financeService;

    @Test
    void owner_shouldBeTheOnlyAdminAfterMigration() {
        List<BotUser> admins = userService.getAdmins();

        assertEquals(1, admins.size());
        assertEquals(123456789L, admins.get(0).getTelegramId());
        assertTrue(admins.get(0).isActive());
    }

    @Test
    void requestAccess_shouldCreatePendingUserOnce() {
        BotUser request = userService.requestAccess(555L, "Anna", "anna_k").orElseThrow();

        assertEquals(BotUser.Status.PENDING, request.getStatus());
        assertTrue(userService.requestAccess(555L, "Anna", "anna_k").isEmpty());
        assertTrue(userService.requestAccess(123456789L, "Owner", null).isEmpty());
    }

    @Test
    void approve_shouldActivateAndCreateStarterAccounts() {
        BotUser request = userService.requestAccess(555L, "Anna", null).orElseThrow();

        BotUser approved = userService.approve(request.getId()).orElseThrow();

        assertEquals(BotUser.Status.ACTIVE, approved.getStatus());
        assertEquals(List.of("USD Cash", "USD Card", "EUR Cash", "EUR Card"),
                financeService.getAllAccounts(approved.getId()).stream().map(Account::getName).toList());
        // A second press on the same button changes nothing
        assertTrue(userService.approve(request.getId()).isEmpty());
        assertEquals(4, financeService.getAllAccounts(approved.getId()).size());
    }

    @Test
    void reject_shouldBlockAndCreateNoAccounts() {
        BotUser request = userService.requestAccess(555L, "Anna", null).orElseThrow();

        BotUser rejected = userService.reject(request.getId()).orElseThrow();

        assertEquals(BotUser.Status.BLOCKED, rejected.getStatus());
        assertTrue(financeService.getAllAccounts(rejected.getId()).isEmpty());
        assertTrue(userService.approve(request.getId()).isEmpty());
    }
}
