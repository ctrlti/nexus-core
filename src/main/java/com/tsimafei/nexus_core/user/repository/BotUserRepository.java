package com.tsimafei.nexus_core.user.repository;

import com.tsimafei.nexus_core.user.domain.BotUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BotUserRepository extends JpaRepository<BotUser, Long> {

    Optional<BotUser> findByTelegramId(Long telegramId);

    List<BotUser> findByAdminTrue();

    List<BotUser> findAllByOrderByCreatedAtAsc();
}
