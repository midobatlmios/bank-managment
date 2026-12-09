-- Task 4.9 (DESIGN §10): whether a notification shows in the inbox.
--
-- Preferences apply when the event is handled. A user who turned the in-app channel off for a type
-- but kept email still gets a notifications row, because the email (email_deliveries, task 4.11)
-- points to it; this flag keeps it out of the inbox, the unread count and the stream.
ALTER TABLE notifications
    ADD COLUMN in_app BOOLEAN NOT NULL DEFAULT TRUE AFTER link;
