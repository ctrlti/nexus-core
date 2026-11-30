package com.tsimafei.nexus_core.reminder.domain;

import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "reminder_events")
public class ReminderEvent {

    public enum Type {
        CREATED,   // targetAt: first trigger time, null for notes
        FIRED,     // targetAt: the time it was due
        SNOOZED,   // targetAt: new trigger time
        NAG_ON,    // minutes: nag interval
        DONE,      // a one-time task or one occurrence of a recurring one
        REMOVED,   // deleted
        FINISHED   // a recurring series stopped for good
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reminder_id", nullable = false)
    private Long reminderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 20)
    private Type type;

    @Column(name = "event_at", nullable = false)
    private LocalDateTime eventAt;

    @Column(name = "target_at")
    private LocalDateTime targetAt;

    private Integer minutes;

    public ReminderEvent() {
    }

    public ReminderEvent(Long reminderId, Type type, LocalDateTime eventAt) {
        this.reminderId = reminderId;
        this.type = type;
        this.eventAt = eventAt;
    }

    public Long getId() { return id; }
    public Long getReminderId() { return reminderId; }
    public Type getType() { return type; }
    public LocalDateTime getEventAt() { return eventAt; }

    public LocalDateTime getTargetAt() { return targetAt; }
    public ReminderEvent targetAt(LocalDateTime targetAt) { this.targetAt = targetAt; return this; }

    public Integer getMinutes() { return minutes; }
    public ReminderEvent minutes(Integer minutes) { this.minutes = minutes; return this; }
}
