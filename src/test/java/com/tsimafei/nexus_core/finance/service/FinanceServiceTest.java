package com.tsimafei.nexus_core.finance.service;

import com.tsimafei.nexus_core.finance.domain.Account;
import com.tsimafei.nexus_core.finance.domain.Transaction;
import com.tsimafei.nexus_core.finance.repository.AccountRepository;
import com.tsimafei.nexus_core.finance.repository.CategoryRepository;
import com.tsimafei.nexus_core.finance.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FinanceServiceTest {

    private static final Long USER = 1L;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private NbpExchangeRateService nbpExchangeRateService;

    private FinanceService financeService;

    @BeforeEach
    void setUp() {
        financeService = new FinanceService(
                accountRepository,
                transactionRepository,
                categoryRepository,
                nbpExchangeRateService
        );
    }

    private Account createAccount(String name, String currency, BigDecimal balance) {
        Account account = new Account();
        account.setName(name);
        account.setCurrency(currency);
        account.setBalance(balance);
        return account;
    }

    @Test
    void addTransaction_income_shouldIncreaseBalance() {
        Account account = createAccount("Main", "PLN", BigDecimal.valueOf(100.00));
        when(accountRepository.findByUserIdAndName(USER, "Main")).thenReturn(Optional.of(account));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));

        financeService.addTransaction(USER, "Main", BigDecimal.valueOf(50.00), "INCOME", "Salary bonus");

        assertEquals(BigDecimal.valueOf(150.00), account.getBalance());
        verify(accountRepository).save(account);
        verify(transactionRepository).save(any(Transaction.class));
    }

    @Test
    void addTransaction_expense_shouldDecreaseBalance() {
        Account account = createAccount("Main", "PLN", BigDecimal.valueOf(100.00));
        when(accountRepository.findByUserIdAndName(USER, "Main")).thenReturn(Optional.of(account));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));

        financeService.addTransaction(USER, "Main", BigDecimal.valueOf(30.00), "EXPENSE", "Groceries");

        assertEquals(BigDecimal.valueOf(70.00), account.getBalance());
        verify(accountRepository).save(account);
        verify(transactionRepository).save(any(Transaction.class));
    }

    @Test
    void addTransaction_accountNotFound_shouldThrowException() {
        when(accountRepository.findByUserIdAndName(USER, "Unknown")).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () ->
                financeService.addTransaction(USER, "Unknown", BigDecimal.TEN, "EXPENSE", "Test")
        );

        verify(transactionRepository, never()).save(any());
    }

    @Test
    void transfer_successful_shouldUpdateBothBalances() {
        Account from = createAccount("Card", "PLN", BigDecimal.valueOf(500.00));
        Account to = createAccount("Cash", "PLN", BigDecimal.valueOf(100.00));

        when(accountRepository.findByUserIdAndName(USER, "Card")).thenReturn(Optional.of(from));
        when(accountRepository.findByUserIdAndName(USER, "Cash")).thenReturn(Optional.of(to));

        financeService.transfer(USER, "Card", "Cash", BigDecimal.valueOf(200.00), "ATM withdrawal");

        assertEquals(BigDecimal.valueOf(300.00), from.getBalance());
        assertEquals(BigDecimal.valueOf(300.00), to.getBalance());
        verify(accountRepository).save(from);
        verify(accountRepository).save(to);
        verify(transactionRepository, times(2)).save(any(Transaction.class));
    }

    @Test
    void transfer_shouldSaveNoteOnBothTransactions() {
        Account from = createAccount("Card", "PLN", BigDecimal.valueOf(500.00));
        Account to = createAccount("Cash", "PLN", BigDecimal.valueOf(100.00));
        when(accountRepository.findByUserIdAndName(USER, "Card")).thenReturn(Optional.of(from));
        when(accountRepository.findByUserIdAndName(USER, "Cash")).thenReturn(Optional.of(to));

        financeService.transfer(USER, "Card", "Cash", BigDecimal.valueOf(200.00), " ATM withdrawal ");

        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(2)).save(saved.capture());
        assertEquals(List.of("ATM withdrawal", "ATM withdrawal"),
                saved.getAllValues().stream().map(Transaction::getComment).toList());
    }

    @Test
    void transfer_withoutNote_shouldLeaveCommentEmpty() {
        Account from = createAccount("Card", "PLN", BigDecimal.valueOf(500.00));
        Account to = createAccount("Cash", "PLN", BigDecimal.valueOf(100.00));
        when(accountRepository.findByUserIdAndName(USER, "Card")).thenReturn(Optional.of(from));
        when(accountRepository.findByUserIdAndName(USER, "Cash")).thenReturn(Optional.of(to));

        financeService.transfer(USER, "Card", "Cash", BigDecimal.TEN, "");

        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(2)).save(saved.capture());
        saved.getAllValues().forEach(tx -> assertNull(tx.getComment()));
    }

    @Test
    void getTotalInPln_shouldIncludeAllCurrencies() {
        when(accountRepository.findByUserIdOrderByIdAsc(USER)).thenReturn(List.of(
                createAccount("PLN Card", "PLN", new BigDecimal("100.00")),
                createAccount("USD Cash", "USD", new BigDecimal("10.00")),
                createAccount("USD Card", "USD", new BigDecimal("5.00")),
                createAccount("EUR Cash", "EUR", new BigDecimal("2.00"))));
        when(nbpExchangeRateService.getRate("PLN")).thenReturn(BigDecimal.ONE);
        when(nbpExchangeRateService.getRate("USD")).thenReturn(new BigDecimal("4.00"));
        when(nbpExchangeRateService.getRate("EUR")).thenReturn(new BigDecimal("4.30"));

        // 100 + 15 * 4.00 + 2 * 4.30
        assertEquals(new BigDecimal("168.60"), financeService.getTotalInPln(USER));
        verify(nbpExchangeRateService, times(1)).getRate("USD");
    }

    @Test
    void addTransaction_nonPositiveAmount_shouldThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> financeService.addTransaction(USER, "Main", BigDecimal.ZERO, "EXPENSE", ""));
        assertThrows(IllegalArgumentException.class,
                () -> financeService.addTransaction(USER, "Main", new BigDecimal("-5"), "EXPENSE", ""));
        verify(accountRepository, never()).save(any());
    }

    @Test
    void createAccount_shouldSetType() {
        when(accountRepository.findByUserIdAndName(USER, "PLN Cash")).thenReturn(Optional.empty());
        when(accountRepository.save(any(Account.class))).thenAnswer(i -> i.getArgument(0));

        Account account = financeService.createAccount(USER, "PLN Cash", "pln", "cash");

        assertEquals("CASH", account.getType());
        assertEquals("PLN", account.getCurrency());
        assertEquals(BigDecimal.ZERO, account.getBalance());
    }

    @Test
    void createAccount_unknownType_shouldThrow() {
        when(accountRepository.findByUserIdAndName(USER, "X")).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> financeService.createAccount(USER, "X", "PLN", "crypto"));
        verify(accountRepository, never()).save(any());
    }

    @Test
    void transfer_differentCurrencies_shouldThrowException() {
        Account from = createAccount("Card PLN", "PLN", BigDecimal.valueOf(500.00));
        Account to = createAccount("Cash USD", "USD", BigDecimal.valueOf(100.00));

        when(accountRepository.findByUserIdAndName(USER, "Card PLN")).thenReturn(Optional.of(from));
        when(accountRepository.findByUserIdAndName(USER, "Cash USD")).thenReturn(Optional.of(to));

        assertThrows(IllegalArgumentException.class, () ->
                financeService.transfer(USER, "Card PLN", "Cash USD", BigDecimal.valueOf(50.00), "Exchange")
        );

        verify(transactionRepository, never()).save(any());
    }
}