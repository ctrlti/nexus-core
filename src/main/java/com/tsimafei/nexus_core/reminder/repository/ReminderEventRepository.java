package com.tsimafei.nexus_core.reminder.repository;

import com.tsimafei.nexus_core.reminder.domain.ReminderEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReminderEventRepository extends JpaRepository<ReminderEvent, Long> {

    List<ReminderEvent> findByReminderIdOrderByEventAtAscIdAsc(Long reminderId);
}
