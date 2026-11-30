package com.tsimafei.nexus_core.reminder.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "reminders")
public class Reminder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String text;

    @Column(name = "remind_at")
    private LocalDateTime remindAt;

    @Column(name = "repeat_interval", nullable = false, length = 20)
    private String repeatInterval = "NONE";

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "nag_interval_minutes")
    private Integer nagIntervalMinutes;

    // Used by recurring reminders only, remindAt keeps the regular schedule
    @Column(name = "snoozed_until")
    private LocalDateTime snoozedUntil;

    public LocalDateTime getSnoozedUntil() { return snoozedUntil; }
    public void setSnoozedUntil(LocalDateTime snoozedUntil) { this.snoozedUntil = snoozedUntil; }

    // Monthly reminders only: the day of month they should fire on
    @Column(name = "repeat_day")
    private Integer repeatDay;

    public Integer getRepeatDay() { return repeatDay; }
    public void setRepeatDay(Integer repeatDay) { this.repeatDay = repeatDay; }

    public boolean isRecurring() { return !"NONE".equalsIgnoreCase(repeatInterval); }

    public Integer getNagIntervalMinutes() { return nagIntervalMinutes; }
    public void setNagIntervalMinutes(Integer nagIntervalMinutes) { this.nagIntervalMinutes = nagIntervalMinutes; }

    public Reminder() {}

    public Reminder(String text, LocalDateTime remindAt, String repeatInterval) {
        this.text = text;
        this.remindAt = remindAt;
        this.repeatInterval = repeatInterval != null ? repeatInterval : "NONE";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getText() { return text; }
    public void setText(String text) { this.text = text; }

    public LocalDateTime getRemindAt() { return remindAt; }
    public void setRemindAt(LocalDateTime remindAt) { this.remindAt = remindAt; }

    public String getRepeatInterval() { return repeatInterval; }
    public void setRepeatInterval(String repeatInterval) { this.repeatInterval = repeatInterval; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}