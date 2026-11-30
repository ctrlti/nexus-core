package com.tsimafei.nexus_core.user.service;

import com.tsimafei.nexus_core.user.domain.BotUser;
import com.tsimafei.nexus_core.user.repository.BotUserRepository;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class UserService {

    private final BotUserRepository userRepository;

    public UserService(BotUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public Optional<BotUser> findByTelegramId(long telegramId) {
        return userRepository.findByTelegramId(telegramId);
    }

    public Optional<BotUser> findById(Long id) {
        return userRepository.findById(id);
    }
}
