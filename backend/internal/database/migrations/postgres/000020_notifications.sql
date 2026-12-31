-- In-app notification feed. The notifications service has written these rows
-- since it was built, but no table existed for them, so every Create failed and
-- the error was logged away.
CREATE TABLE notifications (id UUID PRIMARY KEY, user_id UUID NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, type TEXT NOT NULL, data TEXT, is_read BOOLEAN NOT NULL DEFAULT FALSE, created_at TIMESTAMPTZ NOT NULL);
CREATE INDEX IF NOT EXISTS idx_notifications_user_created ON notifications(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_notifications_user_unread ON notifications(user_id, is_read) WHERE is_read = FALSE;
