package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.assessment.AssessmentMessaging;
import com.ieltspath.events.assessment.GradingPoolWaitingTopology;
import com.ieltspath.events.assessment.GradingPoolWaitingV1;
import com.ieltspath.events.messaging.DeadLetterReplayer;
import com.ieltspath.events.messaging.MessageHeaders;
import com.ieltspath.notification.application.ExaminerRoster;
import com.ieltspath.notification.application.LearningMailRepository;
import com.ieltspath.notification.application.MailSender;
import com.ieltspath.notification.application.RenderedMail;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Testcontainers
@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false", "spring.config.import=", "eureka.client.enabled=false",
        "app.auth.internal-jwt-issuer=urn:test:gateway",
        "app.auth.internal-jwt-secret=dGVzdC1vbmx5LWludGVybmFsLWp3dC1zaWduaW5nLWtleQ==",
        "notification.mail.enabled=true", "spring.mail.host=localhost", "notification.mail.from=no-reply@ieltspath.test",
        "notification.mail.frontend-base-url=https://learn.example.test",
        "notification.mail.api-base-url=https://api.example.test",
        "notification.mail.unsubscribe-secret=test-secret-with-enough-length"
})
class GradingPoolWaitingBrokerIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");
    @Container static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withExposedPorts(5672).waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.rabbitmq.host", RABBIT::getHost);
        r.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
    }

    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired LearningMailRepository contacts;
    @Autowired DeadLetterReplayer replayer;
    @MockitoBean ExaminerRoster roster;
    @MockitoBean MailSender sender;
    private final UUID first = UUID.randomUUID(), second = UUID.randomUUID();

    @BeforeEach
    void clean() {
        for (String queue : List.of(GradingPoolWaitingTopology.QUEUE, GradingPoolWaitingTopology.RETRY_QUEUE,
                GradingPoolWaitingTopology.DLQ)) rabbit.execute(channel -> channel.queuePurge(queue));
        jdbc.update("DELETE FROM mail_deliveries");
        jdbc.update("DELETE FROM mail_daily_cap_reservations");
        contacts.upsertContact(first, "first@example.test", "Cô Lan", Instant.now());
        contacts.upsertContact(second, "second@example.test", "Thầy Minh", Instant.now());
        when(roster.activeExaminerIds()).thenReturn(List.of(first, second));
    }

    @Test
    void duplicateDigestSendsOneMailToEachExaminer() throws Exception {
        var event = event("hour:2026-12-09T09:00:00Z");
        publish(event, 0);
        verify(sender, timeout(10000).times(2)).send(anyString(), any());
        publish(event, 0);
        verify(roster, timeout(10000).times(2)).activeExaminerIds();
        awaitDeliveries(2);
        verify(sender, after(300).times(2)).send(anyString(), any());
        var mail = ArgumentCaptor.forClass(RenderedMail.class);
        verify(sender).send(eq("first@example.test"), mail.capture());
        assertTrue(mail.getValue().text().contains("5"));
        assertTrue(mail.getValue().text().contains("2"));
        assertTrue(mail.getValue().text().contains("1"));
        assertTrue(mail.getValue().html().contains("https://learn.example.test/examiner/grading/writing"));
        assertTrue(mail.getValue().html().contains("/mail/unsubscribe"));
    }

    @Test
    void emptyRosterIsAcknowledgedWithoutMail() throws Exception {
        when(roster.activeExaminerIds()).thenReturn(List.of());
        publish(event("hour:2026-12-09T10:00:00Z"), 0);
        verify(roster, timeout(10000)).activeExaminerIds();
        verify(sender, after(300).never()).send(anyString(), any());
        assertNull(rabbit.receive(GradingPoolWaitingTopology.RETRY_QUEUE));
        assertNull(rabbit.receive(GradingPoolWaitingTopology.DLQ));
    }

    @Test
    void rosterFailureRetriesAndExhaustedMessageCanBeReplayed() throws Exception {
        when(roster.activeExaminerIds()).thenThrow(new IllegalStateException("Unavailable"));
        var event = event("hour:2026-12-09T11:00:00Z");
        publish(event, 0);
        Message retry = rabbit.receive(GradingPoolWaitingTopology.RETRY_QUEUE, 10000);
        assertNotNull(retry);
        assertEquals(1, ((Number) retry.getMessageProperties().getHeader(MessageHeaders.RETRY_COUNT)).intValue());
        publish(event, 5);
        Message parked = rabbit.receive(GradingPoolWaitingTopology.DLQ, 10000);
        assertNotNull(parked);
        rabbit.send("", GradingPoolWaitingTopology.DLQ, parked);
        awaitQueued(GradingPoolWaitingTopology.DLQ);
        doReturn(List.of(first, second)).when(roster).activeExaminerIds();
        assertEquals(1, replayer.replay(GradingPoolWaitingTopology.DLQ, 10).moved());
        verify(sender, timeout(10000).times(2)).send(anyString(), any());
        awaitDeliveries(2);
    }

    @Test
    void partialSendFailureRetriesOnlyTheUnsentExaminer() throws Exception {
        doThrow(new IllegalStateException("Unavailable")).doNothing().when(sender).send(eq("second@example.test"), any());
        var event = event("hour:2026-12-09T12:00:00Z");
        publish(event, 0);
        Message retry = rabbit.receive(GradingPoolWaitingTopology.RETRY_QUEUE, 10000);
        assertNotNull(retry);
        rabbit.send(AssessmentMessaging.EXCHANGE, GradingPoolWaitingV1.EVENT_TYPE, retry);
        verify(sender, timeout(10000).times(2)).send(eq("second@example.test"), any());
        awaitDeliveries(2);
        verify(sender, times(1)).send(eq("first@example.test"), any());
    }

    @Test
    void fourthNonSecurityMailIsHeldWithoutRetry() throws Exception {
        when(roster.activeExaminerIds()).thenReturn(List.of(first));
        for (int hour = 1; hour <= 3; hour++) {
            publish(event("hour:2026-12-09T0" + hour + ":00:00Z"), 0);
            awaitDeliveries(hour);
        }
        publish(event("hour:2026-12-09T04:00:00Z"), 0);
        verify(roster, timeout(10000).times(4)).activeExaminerIds();
        verify(sender, after(300).times(3)).send(eq("first@example.test"), any());
        assertNull(rabbit.receive(GradingPoolWaitingTopology.RETRY_QUEUE));
    }

    @Test
    void invalidMessageIsDeadLetteredWithoutMail() {
        rabbit.send(AssessmentMessaging.EXCHANGE, GradingPoolWaitingV1.EVENT_TYPE,
                MessageBuilder.withBody("invalid".getBytes(java.nio.charset.StandardCharsets.UTF_8)).build());
        assertNotNull(rabbit.receive(GradingPoolWaitingTopology.DLQ, 10000));
        verifyNoInteractions(sender, roster);
    }

    private GradingPoolWaitingV1 event(String period) {
        return new GradingPoolWaitingV1(UUID.randomUUID(), GradingPoolWaitingV1.EVENT_TYPE,
                Instant.parse(period.substring(5)), period, 5, 2, 1);
    }

    private void publish(GradingPoolWaitingV1 event, int retry) throws Exception {
        rabbit.send(AssessmentMessaging.EXCHANGE, GradingPoolWaitingV1.EVENT_TYPE,
                MessageBuilder.withBody(json.writeValueAsBytes(event)).setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setMessageId(event.eventId().toString()).setHeader(MessageHeaders.RETRY_COUNT, retry).build());
    }

    /** Publishing is asynchronous: wait until the broker holds the message before reading the queue again. */
    private void awaitQueued(String queue) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (rabbit.<Long>execute(channel -> channel.messageCount(queue)) > 0) return;
            Thread.sleep(100);
        }
        fail("No message in " + queue);
    }

    private void awaitDeliveries(int expected) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (expected == jdbc.queryForObject("SELECT count(*) FROM mail_deliveries WHERE template='examiner-pool-waiting'", Integer.class)) return;
            Thread.sleep(100);
        }
        fail("Expected " + expected + " deliveries");
    }
}
