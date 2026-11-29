-- One extra trigger (snooze or nag) that does not move the regular schedule
ALTER TABLE reminders ADD COLUMN snoozed_until TIMESTAMP;
