package com.ieltspath.notification.infrastructure.push;

import com.ieltspath.notification.domain.vo.Notification;
import com.ieltspath.notification.domain.vo.NotificationData;
import com.ieltspath.notification.infrastructure.persistence.NotificationDeviceRepositoryAdapter;
import com.ieltspath.notification.infrastructure.persistence.NotificationRepositoryAdapter;
import com.ieltspath.notification.infrastructure.persistence.PushDeliveryRepositoryAdapter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The data of a push is built from the row the delivery job loads, so a tap on the push can open the reported result.
 * The payload test builds a notification by hand; this one goes from a stored notification to the payload.
 */
@Testcontainers(disabledWithoutDocker = true)
class PushDeliveryPayloadIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");
    static JdbcTemplate jdbc;
    static NotificationDeviceRepositoryAdapter devices;
    static NotificationRepositoryAdapter notifications;
    static PushDeliveryRepositoryAdapter deliveries;
    static TransactionTemplate transactions;

    @BeforeAll
    static void setup() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("filesystem:src/main/resources/db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        devices = new NotificationDeviceRepositoryAdapter(jdbc);
        notifications = new NotificationRepositoryAdapter(jdbc);
        deliveries = new PushDeliveryRepositoryAdapter(jdbc);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notification_push_deliveries");
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM notification_devices");
    }

    @Test
    void aReportedResultReachesThePushPayloadFromTheStoredDelivery() {
        UUID user = UUID.randomUUID(), event = UUID.randomUUID();
        UUID report = UUID.randomUUID(), subject = UUID.randomUUID(), attempt = UUID.randomUUID();
        registerDevice(user);
        Notification stored = new Notification(event, UUID.randomUUID(), user, "learning.ai-result-report-decided.v1", null, null, null,
                Instant.now(), null, "Báo cáo của bạn đã được xem xét", "Giám khảo đã chấp nhận báo cáo.",
                new NotificationData(report, "WRITING_SUBMISSION", subject, attempt));
        var job = enqueueAndClaim(stored);

        var snapshot = deliveries.loadCurrentBinding(job);

        assertNotNull(snapshot);
        assertEquals("Báo cáo của bạn đã được xem xét", snapshot.notification().title());
        assertEquals("Giám khảo đã chấp nhận báo cáo.", snapshot.notification().body());
        var payload = FcmPushSender.payload(snapshot.notification());
        assertEquals(report.toString(), payload.get("reportId"));
        assertEquals("WRITING_SUBMISSION", payload.get("subjectType"));
        assertEquals(subject.toString(), payload.get("subjectId"));
        assertEquals(attempt.toString(), payload.get("attemptId"));
    }

    @Test
    void aNotificationWithoutAReportKeepsThePlainPayload() {
        UUID user = UUID.randomUUID(), event = UUID.randomUUID();
        registerDevice(user);
        Notification stored = new Notification(event, UUID.randomUUID(), user, "community.user-followed.v1", null, null,
                null, Instant.now(), null);
        var job = enqueueAndClaim(stored);

        var snapshot = deliveries.loadCurrentBinding(job);

        assertNotNull(snapshot);
        var payload = FcmPushSender.payload(snapshot.notification());
        assertEquals(event.toString(), payload.get("notificationId"));
        assertFalse(payload.containsKey("reportId"));
        assertFalse(payload.containsKey("subjectType"));
        assertFalse(payload.containsKey("subjectId"));
        assertFalse(payload.containsKey("attemptId"));
    }

    private static void registerDevice(UUID user) {
        transactions.executeWithoutResult(tx ->
                devices.register(user, UUID.randomUUID(), null, "FCM", "ANDROID", "token-" + user, "1.0"));
    }

    private static com.ieltspath.notification.domain.vo.PushDeliveryJob enqueueAndClaim(Notification notification) {
        transactions.executeWithoutResult(tx -> {
            notifications.insertIfAbsent(notification.id(), notification);
            deliveries.enqueueFor(notification);
        });
        Instant now = Instant.now().plusSeconds(1);
        return transactions.execute(tx -> deliveries.claimDue(now, 1, now.plusSeconds(120), 8).getFirst());
    }
}
