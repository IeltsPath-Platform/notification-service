package com.ieltspath.notification.infrastructure.persistence;

import com.ieltspath.notification.application.ProcessedSessionRevocationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class JdbcProcessedSessionRevocationStore implements ProcessedSessionRevocationStore {
    private final JdbcTemplate jdbc;

    public JdbcProcessedSessionRevocationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markProcessed(UUID eventId, UUID userId) {
        return jdbc.update("""
                INSERT INTO processed_session_revocations (event_id, user_id) VALUES (?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """, eventId, userId) == 1;
    }
}
