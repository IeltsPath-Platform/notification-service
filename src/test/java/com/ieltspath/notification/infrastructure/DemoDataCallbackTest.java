package com.ieltspath.notification.infrastructure;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The inbox the demo-data callback writes for two test learners. */
@Testcontainers(disabledWithoutDocker = true)
class DemoDataCallbackTest {
    private static final String PREMIUM = "'00000000-0000-0000-0000-000000001013'";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");

    private final DriverManagerDataSource dataSource = new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    @Test
    void inboxIsWrittenOnceAndKeepsWhatTheLearnerRead() {
        migrate(false);
        assertEquals(0, count("SELECT count(*) FROM notifications"));

        migrate(true);
        assertEquals(11, count("SELECT count(*) FROM notifications"));
        assertEquals(2, count("SELECT count(*) FROM notifications WHERE read_at IS NULL AND recipient_id = " + PREMIUM));

        jdbc.update("UPDATE notifications SET read_at = now() WHERE read_at IS NULL");
        migrate(true);
        assertEquals(11, count("SELECT count(*) FROM notifications"));
        assertEquals(0, count("SELECT count(*) FROM notifications WHERE read_at IS NULL"));

        jdbc.update("INSERT INTO deleted_users (user_id) VALUES (" + PREMIUM + "::uuid)");
        jdbc.update("DELETE FROM notifications WHERE recipient_id = " + PREMIUM);
        migrate(true);
        assertEquals(0, count("SELECT count(*) FROM notifications WHERE recipient_id = " + PREMIUM));
    }

    private void migrate(boolean demoData) {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration", "classpath:db/callback")
                .placeholders(Map.of("demoData", String.valueOf(demoData))).load().migrate();
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}
