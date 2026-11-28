package com.ieltspath.notification.infrastructure;

import com.ieltspath.notification.infrastructure.persistence.NotificationDeviceRepositoryAdapter;
import com.ieltspath.notification.infrastructure.persistence.NotificationRepositoryAdapter;
import com.ieltspath.notification.infrastructure.persistence.PushDeliveryRepositoryAdapter;
import com.ieltspath.notification.domain.vo.Notification;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@Testcontainers(disabledWithoutDocker = true)
class NotificationDeviceRepositoryIntegrationTest {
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

    @Test
    void registrationIsIdempotentAndInstallationOwnershipTransferInvalidatesOldVersion() {
        clean();
        UUID installation = UUID.randomUUID(), firstOwner = UUID.randomUUID(), nextOwner = UUID.randomUUID();
        register(firstOwner, installation, "token-one");
        register(firstOwner, installation, "token-one");
        assertEquals(1L, version(installation));

        register(nextOwner, installation, "token-two");
        assertEquals(2L, version(installation));
        transactions.executeWithoutResult(tx -> devices.disable(firstOwner, installation));
        assertEquals(1, activeMappings(installation));
        assertEquals(nextOwner, jdbc.queryForObject("SELECT user_id FROM notification_devices WHERE installation_id=?",
                UUID.class, installation));
    }

    @Test
    void oneActiveInstallationOwnsATokenEvenWhenRegistrationsRace() throws Exception {
        clean();
        UUID user = UUID.randomUUID();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = java.util.stream.IntStream.range(0, 4).<Runnable>mapToObj(index -> () -> {
                UUID installation = UUID.randomUUID();
                register(user, installation, "shared-token");
            }).toList();
            var futures = tasks.stream().map(pool::submit).toList();
            for (var future : futures) future.get(30, TimeUnit.SECONDS);
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notification_devices WHERE active AND token_hash=?",
                Integer.class, sha256("shared-token")));
    }

    @Test
    void notificationEnqueuesOneDeliveryPerActiveDeviceAndRedeliveryAddsNone() {
        clean();
        UUID user = UUID.randomUUID();
        register(user, UUID.randomUUID(), "first-device-token");
        register(user, UUID.randomUUID(), "second-device-token");
        UUID event = UUID.randomUUID();
        Notification notification = new Notification(event, user, user, "access.subscription-granted.v1",
                null, null, null, java.time.Instant.now(), null);

        transactions.executeWithoutResult(tx -> {
            if (notifications.insertIfAbsent(event, notification)) deliveries.enqueueFor(notification);
        });
        transactions.executeWithoutResult(tx -> {
            if (notifications.insertIfAbsent(event, notification)) deliveries.enqueueFor(notification);
        });

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notifications WHERE id=?", Integer.class, event));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM notification_push_deliveries WHERE notification_id=?",
                Integer.class, event));
    }

    @Test
    void enqueueFailureRollsBackNotificationAndDeliveryTogether() {
        clean();
        UUID user = UUID.randomUUID();
        register(user, UUID.randomUUID(), "rollback-token");
        UUID event = UUID.randomUUID();
        Notification notification = new Notification(event, user, user, "access.subscription-granted.v1",
                null, null, null, java.time.Instant.now(), null);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () ->
                transactions.executeWithoutResult(tx -> {
                    notifications.insertIfAbsent(event, notification);
                    deliveries.enqueueFor(notification);
                    throw new IllegalStateException("forced rollback");
                }));

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM notifications WHERE id=?", Integer.class, event));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM notification_push_deliveries WHERE notification_id=?",
                Integer.class, event));
    }

    @Test
    void claimsAreExclusiveAndAnExpiredLeaseGetsANewFencingId() {
        clean();
        UUID user = UUID.randomUUID();
        register(user, UUID.randomUUID(), "single-token");
        UUID event = UUID.randomUUID();
        Notification notification = new Notification(event, user, user, "community.user-followed.v1",
                null, null, null, java.time.Instant.now(), null);
        transactions.executeWithoutResult(tx -> {
            notifications.insertIfAbsent(event, notification);
            deliveries.enqueueFor(notification);
        });
        java.time.Instant now = java.time.Instant.now().plusSeconds(1);
        var firstClaim = transactions.execute(tx -> deliveries.claimDue(now, 2, now.plusSeconds(120), 8).getFirst());
        int secondClaimCount = transactions.execute(tx -> deliveries.claimDue(now, 2, now.plusSeconds(120), 8).size());
        assertEquals(0, secondClaimCount);

        java.time.Instant afterLease = now.plusSeconds(121);
        var recovered = transactions.execute(tx -> deliveries.claimDue(afterLease, 2, afterLease.plusSeconds(120), 8).getFirst());
        assertEquals(2, recovered.attemptCount());
        org.junit.jupiter.api.Assertions.assertNotEquals(firstClaim.claimId(), recovered.claimId());
        assertEquals(false, deliveries.markSent(firstClaim, afterLease, "stale-message"));
    }

    @Test
    void anOldRegistrationCannotBeMarkedSentAfterOwnershipMoves() {
        clean();
        UUID oldOwner = UUID.randomUUID();
        UUID installation = UUID.randomUUID();
        register(oldOwner, installation, "moving-token");
        UUID event = UUID.randomUUID();
        Notification notification = new Notification(event, oldOwner, oldOwner, "community.user-followed.v1",
                null, null, null, java.time.Instant.now(), null);
        transactions.executeWithoutResult(tx -> {
            notifications.insertIfAbsent(event, notification);
            deliveries.enqueueFor(notification);
        });
        java.time.Instant now = java.time.Instant.now().plusSeconds(1);
        var claim = transactions.execute(tx -> deliveries.claimDue(now, 2, now.plusSeconds(120), 8).getFirst());
        register(UUID.randomUUID(), installation, "moving-token");

        assertEquals(false, deliveries.markSent(claim, now.plusSeconds(2), "stale-message"));
        assertEquals("IN_FLIGHT", jdbc.queryForObject("SELECT status FROM notification_push_deliveries WHERE id=?",
                String.class, claim.id()));
    }

    @Test
    void registrationRemembersTheSessionAndARegistrationAgainReplacesIt() {
        clean();
        UUID user = UUID.randomUUID(), installation = UUID.randomUUID();
        UUID firstSession = UUID.randomUUID(), nextSession = UUID.randomUUID();
        register(user, installation, firstSession, "session-token");
        assertEquals(firstSession, sessionOf(installation));

        register(user, installation, nextSession, "session-token");
        assertEquals(nextSession, sessionOf(installation));
        assertEquals(1L, version(installation), "a new session alone does not change who receives the pushes");

        register(user, installation, null, "session-token");
        assertNull(sessionOf(installation), "a token without a session leaves the session unknown");
    }

    @Test
    void endingSessionsDisablesOnlyTheDevicesOfThoseSessionsOfThatUser() {
        clean();
        UUID user = UUID.randomUUID(), other = UUID.randomUUID();
        UUID revoked = UUID.randomUUID(), kept = UUID.randomUUID();
        UUID revokedPhone = UUID.randomUUID(), keptPhone = UUID.randomUUID(), legacyPhone = UUID.randomUUID();
        UUID otherUsersPhone = UUID.randomUUID();
        register(user, revokedPhone, revoked, "revoked-token");
        register(user, keptPhone, kept, "kept-token");
        register(user, legacyPhone, null, "legacy-token");
        // Session ids are unique, but the user is still part of the match.
        register(other, otherUsersPhone, revoked, "other-token");

        int disabled = transactions.execute(tx -> devices.disableSessions(user, List.of(revoked)));

        assertEquals(1, disabled);
        assertEquals(0, activeMappings(revokedPhone));
        assertEquals(2L, version(revokedPhone), "a queued push to the old registration can no longer be sent");
        assertNotNull(jdbc.queryForObject("SELECT disabled_at FROM notification_devices WHERE installation_id=?",
                java.sql.Timestamp.class, revokedPhone));
        assertEquals(1, activeMappings(keptPhone));
        assertEquals(1, activeMappings(legacyPhone));
        assertEquals(1, activeMappings(otherUsersPhone));
    }

    @Test
    void endingEverySessionDisablesEveryDeviceRegisteredBeforeIt() {
        clean();
        UUID user = UUID.randomUUID();
        UUID phone = UUID.randomUUID(), legacyPhone = UUID.randomUUID(), signedInAgain = UUID.randomUUID();
        register(user, phone, UUID.randomUUID(), "phone-token");
        register(user, legacyPhone, null, "legacy-token");
        register(user, signedInAgain, UUID.randomUUID(), "again-token");
        java.time.Instant revokedAt = java.time.Instant.now().minusSeconds(60);
        // This device registered after the revocation, with a session that started after it.
        jdbc.update("UPDATE notification_devices SET last_registered_at=? WHERE installation_id <> ?",
                java.sql.Timestamp.from(revokedAt.minusSeconds(60)), signedInAgain);

        int disabled = transactions.execute(tx -> devices.disableAllSessions(user, revokedAt, null));

        assertEquals(2, disabled);
        assertEquals(0, activeMappings(phone));
        assertEquals(0, activeMappings(legacyPhone), "a device with an unknown session is off when every session ends");
        assertEquals(1, activeMappings(signedInAgain));
    }

    @Test
    void endingEveryOtherSessionKeepsTheCurrentAndTheUnknownSessions() {
        clean();
        UUID user = UUID.randomUUID(), current = UUID.randomUUID();
        UUID currentPhone = UUID.randomUUID(), otherPhone = UUID.randomUUID(), legacyPhone = UUID.randomUUID();
        register(user, currentPhone, current, "current-token");
        register(user, otherPhone, UUID.randomUUID(), "other-token");
        register(user, legacyPhone, null, "legacy-token");

        int disabled = transactions.execute(tx -> devices.disableAllSessions(user, java.time.Instant.now().plusSeconds(1),
                current));

        assertEquals(1, disabled);
        assertEquals(1, activeMappings(currentPhone));
        assertEquals(0, activeMappings(otherPhone));
        assertEquals(1, activeMappings(legacyPhone), "the request may have come from the device with no session");
    }

    private static void register(UUID user, UUID installation, String token) {
        register(user, installation, null, token);
    }

    private static void register(UUID user, UUID installation, UUID session, String token) {
        transactions.executeWithoutResult(tx -> devices.register(user, installation, session, "FCM", "ANDROID", token, "1.0"));
    }

    private static UUID sessionOf(UUID installation) {
        return jdbc.queryForObject("SELECT session_id FROM notification_devices WHERE installation_id=?", UUID.class,
                installation);
    }

    private static void clean() {
        jdbc.update("DELETE FROM notification_push_deliveries");
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM notification_devices");
    }

    private static long version(UUID installation) {
        return jdbc.queryForObject("SELECT registration_version FROM notification_devices WHERE installation_id=?",
                Long.class, installation);
    }

    private static int activeMappings(UUID installation) {
        return jdbc.queryForObject("SELECT count(*) FROM notification_devices WHERE installation_id=? AND active",
                Integer.class, installation);
    }

    private static String sha256(String token) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
