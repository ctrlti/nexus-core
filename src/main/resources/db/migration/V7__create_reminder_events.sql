-- What happened to each reminder, for history and debugging
CREATE TABLE reminder_events (
    id BIGSERIAL PRIMARY KEY,
    reminder_id BIGINT NOT NULL REFERENCES reminders(id) ON DELETE CASCADE,
    event_type VARCHAR(20) NOT NULL,
    event_at TIMESTAMP NOT NULL,
    target_at TIMESTAMP,
    minutes INTEGER
);

CREATE INDEX idx_reminder_events_reminder ON reminder_events (reminder_id);
CREATE INDEX idx_reminder_events_event_at ON reminder_events (event_at);
