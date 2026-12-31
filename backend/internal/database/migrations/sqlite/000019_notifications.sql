-- In-app notification feed. The notifications service has written these rows
-- since it was built, but no table existed for them, so every Create failed and
-- the error was logged away.
CREATE TABLE notifications (id TEXT PRIMARY KEY, user_id TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, type TEXT NOT NULL, data TEXT, is_read INTEGER NOT NULL DEFAULT 0, created_at TIMESTAMP NOT NULL);
CREATE INDEX IF NOT EXISTS idx_notifications_user_created ON notifications(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_notifications_user_unread ON notifications(user_id, is_read) WHERE is_read = 0;
