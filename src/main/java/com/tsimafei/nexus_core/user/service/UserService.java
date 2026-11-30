package com.tsimafei.nexus_core.user.service;

import com.tsimafei.nexus_core.finance.service.FinanceService;
import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.repository.BotUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class UserService {

    private final BotUserRepository userRepository;
    private final FinanceService financeService;

    public UserService(BotUserRepository userRepository, FinanceService financeService) {
        this.userRepository = userRepository;
        this.financeService = financeService;
    }

    public Optional<BotUser> findByTelegramId(long telegramId) {
        return userRepository.findByTelegramId(telegramId);
    }

    public Optional<BotUser> findById(Long id) {
        return userRepository.findById(id);
    }

    public List<BotUser> getAdmins() {
        return userRepository.findByAdminTrue();
    }

    public List<BotUser> getAllUsers() {
        return userRepository.findAllByOrderByCreatedAtAsc();
    }

    // Keeps the name shown in /users in line with the Telegram profile
    @Transactional
    public void updateProfile(BotUser user, String firstName, String username) {
        if (firstName == null && username == null) {
            return;
        }
        if (!java.util.Objects.equals(user.getFirstName(), firstName) || !java.util.Objects.equals(user.getUsername(), username)) {
            user.setFirstName(firstName);
            user.setUsername(username);
            userRepository.save(user);
        }
    }

    // New people wait for an admin; returns empty if this person is already known
    @Transactional
    public Optional<BotUser> requestAccess(long telegramId, String firstName, String username) {
        if (userRepository.findByTelegramId(telegramId).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(userRepository.save(new BotUser(telegramId, firstName, username, BotUser.Status.PENDING)));
    }

    // Returns the user only if this call changed a pending request
    @Transactional
    public Optional<BotUser> approve(Long userId) {
        return userRepository.findById(userId)
                .filter(user -> user.getStatus() == BotUser.Status.PENDING)
                .map(user -> {
                    user.setStatus(BotUser.Status.ACTIVE);
                    financeService.createDefaultAccounts(user.getId());
                    return userRepository.save(user);
                });
    }

    @Transactional
    public Optional<BotUser> reject(Long userId) {
        return userRepository.findById(userId)
                .filter(user -> user.getStatus() == BotUser.Status.PENDING)
                .map(user -> {
                    user.setStatus(BotUser.Status.BLOCKED);
                    return userRepository.save(user);
                });
    }
}
