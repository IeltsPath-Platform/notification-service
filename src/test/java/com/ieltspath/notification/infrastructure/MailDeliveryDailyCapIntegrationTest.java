package com.ieltspath.notification.infrastructure;

import com.ieltspath.notification.infrastructure.persistence.MailDeliveryRepositoryAdapter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The daily mail cap against the real schema: three slots per learner per day, handed out once per event and template. */
@Testcontainers(disabledWithoutDocker = true)
class MailDeliveryDailyCapIntegrationTest {
    private static final String TEMPLATE = "ai-result-report-resolved";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");

    static JdbcTemplate jdbc;
    static MailDeliveryRepositoryAdapter deliveries;

    @BeforeAll
    static void setupDatabase() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("filesystem:src/main/resources/db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        deliveries = new MailDeliveryRepositoryAdapter(null, jdbc);
    }

    @BeforeEach
    void cleanUp() {
        jdbc.execute("DELETE FROM mail_daily_cap_reservations");
    }

    @Test
    void aLearnerGetsThreeSlotsADayAndTheFourthMailIsHeldBack() {
        UUID learner = UUID.randomUUID();
        LocalDate today = LocalDate.of(2026, 12, 2);
        for (int i = 0; i < 3; i++) {
            assertTrue(deliveries.reserveDailyNonSecuritySlot(learner, today, UUID.randomUUID(), TEMPLATE, Instant.now()));
        }
        assertFalse(deliveries.reserveDailyNonSecuritySlot(learner, today, UUID.randomUUID(), TEMPLATE, Instant.now()));
        assertTrue(deliveries.reserveDailyNonSecuritySlot(learner, today.plusDays(1), UUID.randomUUID(), TEMPLATE, Instant.now()),
                "the next day starts again");
        assertTrue(deliveries.reserveDailyNonSecuritySlot(UUID.randomUUID(), today, UUID.randomUUID(), TEMPLATE, Instant.now()),
                "another learner has their own slots");
    }

    @Test
    void aReleasedSlotCanBeTakenAgainByTheRetryOfTheSameEvent() {
        UUID learner = UUID.randomUUID(), event = UUID.randomUUID();
        LocalDate today = LocalDate.of(2026, 12, 2);

        assertTrue(deliveries.reserveDailyNonSecuritySlot(learner, today, event, TEMPLATE, Instant.now()));
        deliveries.releaseDailyNonSecuritySlot(learner, today, event, TEMPLATE);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM mail_daily_cap_reservations WHERE user_id=?", Integer.class, learner));
        assertTrue(deliveries.reserveDailyNonSecuritySlot(learner, today, event, TEMPLATE, Instant.now()));
    }
}
