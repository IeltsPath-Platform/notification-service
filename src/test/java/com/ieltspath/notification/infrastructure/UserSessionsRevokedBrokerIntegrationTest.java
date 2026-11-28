package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.user.UserMessaging;
import com.ieltspath.events.user.UserSessionsRevokedV1;
import com.ieltspath.notification.domain.repository.NotificationDeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The path inside Notification for "sign-in sessions ended", against a real RabbitMQ and PostgreSQL: the listener
 * switches off the devices of those sessions, applies each event id once, and dead-letters messages it cannot use.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false", "spring.config.import=", "eureka.client.enabled=false",
        "app.auth.internal-jwt-issuer=urn:test:gateway",
        "app.auth.internal-jwt-secret=dGVzdC1vbmx5LWludGVybmFsLWp3dC1zaWduaW5nLWtleQ=="
})
class UserSessionsRevokedBrokerIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");
    @Container
    static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withExposedPorts(5672).waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
    }

    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired NotificationDeviceRepository devices;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notification_push_deliveries");
        jdbc.update("DELETE FROM notification_devices");
        jdbc.update("DELETE FROM processed_session_revocations");
        rabbit.execute(channel -> channel.queuePurge(SessionRevocationMessagingConfig.DEAD_LETTER_QUEUE));
    }

    /** Published the way user-service's relay does: JSON body, the event id as message id, the event type as key. */
    private void publish(byte[] body, String messageId) {
        Message message = MessageBuilder.withBody(body).setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name()).setMessageId(messageId)
                .setType(UserSessionsRevokedV1.EVENT_TYPE).build();
        rabbit.send(UserMessaging.EXCHANGE, UserMessaging.USER_SESSIONS_REVOKED_ROUTING_KEY, message);
    }

    private void publish(UserSessionsRevokedV1 event) throws Exception {
        publish(json.writeValueAsBytes(event), event.eventId().toString());
    }

    private void register(UUID user, UUID installation, UUID session) {
        devices.register(user, installation, session, "FCM", "ANDROID", "token-" + installation, "1.0");
    }

    private boolean active(UUID installation) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT active FROM notification_devices WHERE installation_id=?", Boolean.class, installation));
    }

    private int processed(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_session_revocations WHERE event_id=?",
                Integer.class, eventId);
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(100);
        }
        return false;
    }

    @Test
    void aRevokedSessionSwitchesOffItsDeviceOnceOnly() throws Exception {
        UUID user = UUID.randomUUID(), session = UUID.randomUUID();
        UUID signedOut = UUID.randomUUID(), stillSignedIn = UUID.randomUUID();
        register(user, signedOut, session);
        register(user, stillSignedIn, UUID.randomUUID());
        var event = new UserSessionsRevokedV1(UUID.randomUUID(), UserSessionsRevokedV1.EVENT_TYPE, Instant.now(), user,
                false, List.of(session), null, "USER_REQUEST");

        publish(event);

        assertTrue(eventually(() -> !active(signedOut)), "the device of the revoked session stops receiving pushes");
        assertTrue(active(stillSignedIn));
        assertEquals(1, processed(event.eventId()));

        // The broker delivers at least once. Here the same installation was turned back on in between, so a second
        // application of the old event would switch it off again: the event id must stop that.
        register(user, signedOut, session);
        publish(event);
        Thread.sleep(1500);
        assertTrue(active(signedOut), "a redelivered event changes nothing");
        assertEquals(1, processed(event.eventId()));
        assertNull(rabbit.receive(SessionRevocationMessagingConfig.DEAD_LETTER_QUEUE), "a duplicate is not an error");
    }

    @Test
    void everySessionEndingSwitchesOffEveryDeviceOfTheUser() throws Exception {
        UUID user = UUID.randomUUID(), legacy = UUID.randomUUID(), current = UUID.randomUUID();
        register(user, legacy, null);
        register(user, current, UUID.randomUUID());
        var event = new UserSessionsRevokedV1(UUID.randomUUID(), UserSessionsRevokedV1.EVENT_TYPE,
                Instant.now().plusSeconds(1), user, true, List.of(), null, "PASSWORD_CHANGE");

        publish(event);

        assertTrue(eventually(() -> !active(legacy) && !active(current)));
    }

    @Test
    void aMessageThatCannotBeUsedIsDeadLetteredAndChangesNothing() throws Exception {
        UUID user = UUID.randomUUID(), session = UUID.randomUUID(), installation = UUID.randomUUID();
        register(user, installation, session);

        publish("not json".getBytes(StandardCharsets.UTF_8), UUID.randomUUID().toString());
        assertNotNull(rabbit.receive(SessionRevocationMessagingConfig.DEAD_LETTER_QUEUE, 10_000),
                "an unreadable message goes to the dead-letter queue");

        // Readable, but "these sessions" with no session breaks the contract.
        var broken = new UserSessionsRevokedV1(UUID.randomUUID(), UserSessionsRevokedV1.EVENT_TYPE, Instant.now(),
                user, false, List.of(), null, "LOGOUT");
        publish(broken);
        assertNotNull(rabbit.receive(SessionRevocationMessagingConfig.DEAD_LETTER_QUEUE, 10_000),
                "a contract break is dead-lettered too");

        assertTrue(active(installation));
        assertEquals(0, processed(broken.eventId()));
    }
}
