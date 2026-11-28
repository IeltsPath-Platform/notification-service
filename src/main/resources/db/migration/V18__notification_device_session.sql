-- The sign-in session (access token claim sid) a device registered with, so ending that session stops its pushes.
-- Rows registered before this column existed keep NULL until the app registers again.
ALTER TABLE notification_devices ADD COLUMN session_id UUID;

CREATE INDEX ix_notification_devices_user_session_active
    ON notification_devices (user_id, session_id) WHERE active;

-- One row per user.sessions-revoked.v1 event already applied, so a redelivered event changes nothing.
CREATE TABLE processed_session_revocations (
    event_id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_processed_session_revocations_processed_at
    ON processed_session_revocations (processed_at);
