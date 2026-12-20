package com.ieltspath.notification.infrastructure.persistence;

import com.ieltspath.notification.domain.repository.NotificationRepository;
import com.ieltspath.notification.domain.vo.Notification;
import com.ieltspath.notification.domain.vo.NotificationData;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class NotificationRepositoryAdapter implements NotificationRepository {
    private final JdbcTemplate jdbc;

    public NotificationRepositoryAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public boolean insertIfAbsent(UUID sourceEventId, Notification n) {
        NotificationData data = n.data();
        return jdbc.update("""
                INSERT INTO notifications(id,source_event_id,recipient_id,actor_id,event_type,post_id,comment_id,grading_job_id,
                    created_at,title,body,report_id,subject_type,subject_id,attempt_id)
                SELECT ?,?,?,?,?,?,?,?,?,?,?,?,?,?,?
                WHERE NOT EXISTS (SELECT 1 FROM deleted_users WHERE user_id = ?)
                ON CONFLICT DO NOTHING
                """, n.id(), sourceEventId, n.recipientId(), n.actorId(), n.eventType(), n.postId(), n.commentId(),
                n.gradingJobId(), Timestamp.from(n.createdAt()), n.title(), n.body(),
                data == null ? null : data.reportId(), data == null ? null : data.subjectType(),
                data == null ? null : data.subjectId(), data == null ? null : data.attemptId(), n.recipientId()) > 0;
    }

    @Override
    public List<Notification> findByRecipient(UUID recipientId, int size, long offset) {
        return jdbc.query("""
                SELECT id,actor_id,recipient_id,event_type,post_id,comment_id,grading_job_id,created_at,read_at,
                    title,body,report_id,subject_type,subject_id,attempt_id
                FROM notifications WHERE recipient_id=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new Notification(rs.getObject("id", UUID.class), rs.getObject("actor_id", UUID.class),
                rs.getObject("recipient_id", UUID.class), rs.getString("event_type"), rs.getObject("post_id", UUID.class),
                rs.getObject("comment_id", UUID.class), rs.getObject("grading_job_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant(),
                rs.getString("title"), rs.getString("body"), dataOf(rs)),
                recipientId, size, offset);
    }

    /** The result a notice opens, if it opens one: an answered report, or a finished test, which has no report id. */
    static NotificationData dataOf(ResultSet rs) throws SQLException {
        String subjectType = rs.getString("subject_type");
        if (subjectType == null) return null;
        return new NotificationData(rs.getObject("report_id", UUID.class), subjectType, rs.getObject("subject_id", UUID.class),
                rs.getObject("attempt_id", UUID.class));
    }

    @Override
    public long countUnread(UUID recipientId) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id=? AND read_at IS NULL",
                Long.class, recipientId);
        return count == null ? 0 : count;
    }

    @Override
    public boolean markRead(UUID id, UUID recipientId, Instant readAt) {
        return jdbc.update("UPDATE notifications SET read_at=COALESCE(read_at,?) WHERE id=? AND recipient_id=?",
                Timestamp.from(readAt), id, recipientId) > 0;
    }

    @Override
    public int markAllRead(UUID recipientId, Instant readAt) {
        return jdbc.update("UPDATE notifications SET read_at=? WHERE recipient_id=? AND read_at IS NULL",
                Timestamp.from(readAt), recipientId);
    }

    @Override
    public boolean deleteByRecipient(UUID id, UUID recipientId) {
        return jdbc.update("DELETE FROM notifications WHERE id=? AND recipient_id=?", id, recipientId) > 0;
    }

    @Override
    public int deleteReadByRecipient(UUID recipientId) {
        return jdbc.update("DELETE FROM notifications WHERE recipient_id=? AND read_at IS NOT NULL", recipientId);
    }

    @Override
    public int deleteExpiredBatch(Instant readBefore, Instant unreadBefore, int batchSize) {
        return jdbc.update("""
                WITH expired AS (
                    SELECT id FROM notifications
                    WHERE (read_at IS NOT NULL AND created_at < ?)
                       OR (read_at IS NULL AND created_at < ?)
                    ORDER BY created_at, id
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                DELETE FROM notifications n USING expired e WHERE n.id=e.id
                """, Timestamp.from(readBefore), Timestamp.from(unreadBefore), batchSize);
    }
}
