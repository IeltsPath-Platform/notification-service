package com.ieltspath.notification.infrastructure.persistence;

import com.ieltspath.notification.application.AiReportAlertRepository;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcAiReportAlertRepository implements AiReportAlertRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAiReportAlertRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void recordCreated(UUID reportId, String subjectType, String reason, Instant createdAt, Instant dueAt) {
        jdbc.update("""
                INSERT INTO ai_report_alerts (report_id, subject_type, reason, created_at, due_at)
                VALUES (:id, :subjectType, :reason, :createdAt, :dueAt)
                ON CONFLICT (report_id) DO UPDATE SET subject_type = EXCLUDED.subject_type, reason = EXCLUDED.reason,
                    created_at = EXCLUDED.created_at, due_at = EXCLUDED.due_at
                WHERE ai_report_alerts.created_at IS NULL
                """, new MapSqlParameterSource("id", reportId).addValue("subjectType", subjectType)
                .addValue("reason", reason).addValue("createdAt", Timestamp.from(createdAt))
                .addValue("dueAt", Timestamp.from(dueAt)));
    }

    @Override
    public void recordResolved(UUID reportId, Instant resolvedAt) {
        jdbc.update("""
                INSERT INTO ai_report_alerts (report_id, resolved_at) VALUES (:id, :resolvedAt)
                ON CONFLICT (report_id) DO UPDATE SET resolved_at = EXCLUDED.resolved_at
                WHERE ai_report_alerts.resolved_at IS NULL
                """, new MapSqlParameterSource("id", reportId).addValue("resolvedAt", Timestamp.from(resolvedAt)));
    }

    @Override
    public List<Alert> undigested(int limit) {
        return jdbc.query("""
                SELECT report_id, subject_type, reason, created_at, due_at FROM ai_report_alerts
                WHERE digested_at IS NULL AND resolved_at IS NULL AND created_at IS NOT NULL
                ORDER BY created_at, report_id LIMIT :limit
                """, new MapSqlParameterSource("limit", limit), (row, index) -> new Alert(
                row.getObject("report_id", UUID.class), row.getString("subject_type"), row.getString("reason"),
                row.getTimestamp("created_at").toInstant(), row.getTimestamp("due_at").toInstant()));
    }

    @Override
    public long countOverdue(Instant now) {
        Long overdue = jdbc.queryForObject("""
                SELECT count(*) FROM ai_report_alerts WHERE resolved_at IS NULL AND due_at < :now
                """, new MapSqlParameterSource("now", Timestamp.from(now)), Long.class);
        return overdue == null ? 0 : overdue;
    }

    @Override
    public List<UUID> markDigested(Collection<UUID> reportIds, Instant at) {
        if (reportIds.isEmpty()) return List.of();
        return jdbc.queryForList("""
                UPDATE ai_report_alerts SET digested_at = :at
                WHERE report_id IN (:ids) AND digested_at IS NULL AND resolved_at IS NULL
                RETURNING report_id
                """, new MapSqlParameterSource("ids", reportIds).addValue("at", Timestamp.from(at)), UUID.class);
    }

    @Override
    public int deleteResolvedBefore(Instant before) {
        return jdbc.update("DELETE FROM ai_report_alerts WHERE resolved_at < :before",
                new MapSqlParameterSource("before", Timestamp.from(before)));
    }
}
