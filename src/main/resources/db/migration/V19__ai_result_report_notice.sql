-- A notice can carry its own text and the AI result it opens: the examiner's answer to a learner's report of an AI result.
-- All six columns stay null for every older type. The examiner's note is not stored here; it only goes out by mail.
ALTER TABLE notifications
    ADD COLUMN title VARCHAR(200),
    ADD COLUMN body VARCHAR(500),
    ADD COLUMN report_id UUID,
    ADD COLUMN subject_type VARCHAR(40),
    ADD COLUMN subject_id UUID,
    ADD COLUMN attempt_id UUID;

ALTER TABLE notification_preferences DROP CONSTRAINT notification_preferences_event_type_check;

ALTER TABLE notification_preferences ADD CONSTRAINT notification_preferences_event_type_check CHECK (event_type IN (
    'community.post-commented.v1',
    'community.comment-replied.v1',
    'community.comment-mentioned.v1',
    'community.post-reacted.v1',
    'community.user-followed.v1',
    'assessment.grading-requested.v1',
    'assessment.grading-due-soon.v1',
    'assessment.grading-overdue.v1',
    'assessment.grading-completed.v1',
    'access.subscription-granted.v1',
    'access.subscription-expiry-notice.v1',
    'assessment.result-ready.v1',
    'library.vocabulary-review-due.v1',
    'learning.ai-result-report-resolved.v1'
));
