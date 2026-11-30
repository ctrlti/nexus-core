package com.tsimafei.nexus_core.reminder.repository;

import com.tsimafei.nexus_core.reminder.domain.Reminder;
import com.tsimafei.nexus_core.user.domain.BotUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ReminderRepository extends JpaRepository<Reminder, Long> {

    // Due reminders of all users with the given status, for the scheduler
    @Query("SELECT r FROM Reminder r WHERE r.active = true AND ("
            + "(r.remindAt IS NOT NULL AND r.remindAt <= :now) OR "
            + "(r.snoozedUntil IS NOT NULL AND r.snoozedUntil <= :now)) "
            + "AND r.userId IN (SELECT u.id FROM BotUser u WHERE u.status = :status)")
    List<Reminder> findDueReminders(LocalDateTime now, BotUser.Status status);

    List<Reminder> findByUserIdAndActiveTrueOrderByCreatedAtDesc(Long userId);

    Optional<Reminder> findByIdAndUserId(Long id, Long userId);
}
