-- Learners' reports of AI results that the examiners are alerted about in an hourly digest. One row per report: written
-- when the report is sent (AiResultReportCreated.v1), marked when a digest named it, closed when an examiner decided it
-- (AiResultReportResolved.v1). A decision can arrive before the report itself, so every column but the id may be empty
-- until both events are in. No learner id or note is kept.
CREATE TABLE ai_report_alerts (
    report_id UUID PRIMARY KEY,
    subject_type VARCHAR(30),
    reason VARCHAR(20),
    created_at TIMESTAMPTZ,
    due_at TIMESTAMPTZ,
    digested_at TIMESTAMPTZ,
    resolved_at TIMESTAMPTZ
);
-- The digest reads the open reports: new ones and those past their deadline.
CREATE INDEX idx_ai_report_alerts_open ON ai_report_alerts (due_at) WHERE resolved_at IS NULL;
