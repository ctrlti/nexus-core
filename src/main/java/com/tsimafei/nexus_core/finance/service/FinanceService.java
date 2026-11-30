package com.tsimafei.nexus_core.finance.service;

import com.tsimafei.nexus_core.finance.domain.Account;
import com.tsimafei.nexus_core.finance.domain.Category;
import com.tsimafei.nexus_core.finance.domain.Transaction;
import com.tsimafei.nexus_core.finance.repository.AccountRepository;
import com.tsimafei.nexus_core.finance.repository.CategoryRepository;
import com.tsimafei.nexus_core.finance.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class FinanceService {

    private static final Set<String> ACCOUNT_TYPES = Set.of("CASH", "CARD");

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final CategoryRepository categoryRepository;
    private final NbpExchangeRateService exchangeRateService;

    public FinanceService(AccountRepository accountRepository,
                          TransactionRepository transactionRepository,
                          CategoryRepository categoryRepository,
                          NbpExchangeRateService exchangeRateService) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.categoryRepository = categoryRepository;
        this.exchangeRateService = exchangeRateService;
    }

    public List<Account> getAllAccounts() {
        return accountRepository.findAll();
    }

    @Transactional
    public Transaction addTransaction(String accountName, BigDecimal amount, String type, String comment) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        Account account = accountRepository.findByName(accountName)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountName));

        // Every transaction goes to "Other" until categories can be picked
        Category category = categoryRepository.findByNameIgnoreCase("Other")
                .orElseGet(() -> categoryRepository.save(new Category("Other", type.toUpperCase())));

        BigDecimal currentBalance = account.getBalance();
        BigDecimal newBalance = "INCOME".equalsIgnoreCase(type)
                ? currentBalance.add(amount)
                : currentBalance.subtract(amount);

        account.setBalance(newBalance);
        accountRepository.save(account);

        Transaction transaction = new Transaction();
        transaction.setAccount(account);
        transaction.setAmount(amount);
        transaction.setType(type.toUpperCase());
        transaction.setCategory(category);
        transaction.setComment(comment);

        return transactionRepository.save(transaction);
    }

    public List<Transaction> getRecentTransactions() {
        return transactionRepository.findTop10WithAccount();
    }

    public BigDecimal getTotalInPln() {
        BigDecimal totalPln = BigDecimal.ZERO;
        // One rate request per currency, PLN rate is 1
        Map<String, BigDecimal> rates = new HashMap<>();

        for (Account account : accountRepository.findAll()) {
            String currency = account.getCurrency().toUpperCase();
            BigDecimal rate = rates.computeIfAbsent(currency, exchangeRateService::getRate);
            totalPln = totalPln.add(account.getBalance().multiply(rate));
        }

        return totalPln.setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional
    public void transfer(String fromAccountName, String toAccountName, BigDecimal amount, String note) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Transfer amount must be positive");
        }

        if (fromAccountName.equalsIgnoreCase(toAccountName)) {
            throw new IllegalArgumentException("Cannot transfer to the same account");
        }

        Account fromAccount = accountRepository.findByName(fromAccountName)
                .orElseThrow(() -> new IllegalArgumentException("Source account not found: " + fromAccountName));

        Account toAccount = accountRepository.findByName(toAccountName)
                .orElseThrow(() -> new IllegalArgumentException("Target account not found: " + toAccountName));

        if (!fromAccount.getCurrency().equalsIgnoreCase(toAccount.getCurrency())) {
            throw new IllegalArgumentException("Cross-currency transfer is not supported");
        }

        fromAccount.setBalance(fromAccount.getBalance().subtract(amount));
        toAccount.setBalance(toAccount.getBalance().add(amount));

        accountRepository.save(fromAccount);
        accountRepository.save(toAccount);

        String comment = (note == null || note.isBlank()) ? null : note.trim();

        Transaction outTransaction = new Transaction();
        outTransaction.setAccount(fromAccount);
        outTransaction.setAmount(amount);
        outTransaction.setType("EXPENSE");
        outTransaction.setComment(comment);
        transactionRepository.save(outTransaction);

        Transaction inTransaction = new Transaction();
        inTransaction.setAccount(toAccount);
        inTransaction.setAmount(amount);
        inTransaction.setType("INCOME");
        inTransaction.setComment(comment);
        transactionRepository.save(inTransaction);
    }

    @Transactional
    public Account createAccount(String name, String currency, String type) {
        if (accountRepository.findByName(name).isPresent()) {
            throw new IllegalArgumentException("Account with name '" + name + "' already exists.");
        }
        String accountType = type.toUpperCase();
        if (!ACCOUNT_TYPES.contains(accountType)) {
            throw new IllegalArgumentException("Account type must be CASH or CARD");
        }

        Account account = new Account();
        account.setName(name);
        account.setCurrency(currency.toUpperCase());
        account.setType(accountType);
        account.setBalance(BigDecimal.ZERO);

        return accountRepository.save(account);
    }
}