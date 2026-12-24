package com.ieltspath.notification.infrastructure;

import com.ieltspath.notification.infrastructure.persistence.JdbcDeletedUserStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Deleting an account removes its notifications and leaves those of other accounts alone. */
@Testcontainers(disabledWithoutDocker = true)
class UserDeletionIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");

    private static JdbcTemplate jdbc;
    private static DriverManagerDataSource dataSource;

    @BeforeAll
    static void migrate() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void deletingAnAccountRemovesItsNotificationsOnly() {
        UUID other = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        UUID otherNotice = notification(other);
        notification(deleted);

        var store = new JdbcDeletedUserStore(jdbc);
        UUID eventId = UUID.randomUUID();
        store.recordDeletion(eventId, deleted, Instant.now());
        new UserDeletionJobWorker(store, new DataSourceTransactionManager(dataSource), 300, 10).processPending();

        assertThat(jdbc.queryForObject("SELECT status FROM user_deletion_jobs WHERE event_id = ?", String.class, eventId))
                .isEqualTo("DONE");
        assertThat(count("SELECT count(*) FROM notifications WHERE recipient_id = ?", deleted)).isZero();
        assertThat(count("SELECT count(*) FROM notifications WHERE id = ?", otherNotice))
                .as("the other account keeps its inbox").isEqualTo(1);
    }

    private static UUID notification(UUID recipient) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notifications (id, source_event_id, recipient_id, actor_id, event_type, created_at)
                VALUES (?, ?, ?, ?, 'COMMENT_CREATED', now())
                """, id, UUID.randomUUID(), recipient, UUID.randomUUID());
        return id;
    }

    private static int count(String sql, UUID id) {
        Integer value = jdbc.queryForObject(sql, Integer.class, id);
        return value == null ? 0 : value;
    }
}
