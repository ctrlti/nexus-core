-- Day of month a monthly reminder belongs to, so short months do not shift it for good
ALTER TABLE reminders ADD COLUMN repeat_day INTEGER;

UPDATE reminders SET repeat_day = CAST(EXTRACT(DAY FROM remind_at) AS INTEGER)
WHERE repeat_interval = 'MONTHLY' AND remind_at IS NOT NULL;
