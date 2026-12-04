package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.events.messaging.DeadLetterReplayer;
import com.ieltspath.notification.application.LearningMailRepository;
import com.ieltspath.notification.application.MailSender;
import com.ieltspath.notification.application.RenderedMail;
import com.ieltspath.notification.domain.repository.NotificationRepository;
import com.ieltspath.notification.domain.vo.Notification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The whole path for "an examiner answered a learner's report of an AI result" against a real RabbitMQ and PostgreSQL:
 * Notification declares its queues on Learning's exchange, stores one inbox item per event, pushes it, mails the learner
 * through the learning-mail path (real templates, mail sender replaced), and dead-letters what it cannot use.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false", "spring.config.import=", "eureka.client.enabled=false",
        "app.auth.internal-jwt-issuer=urn:test:gateway",
        "app.auth.internal-jwt-secret=dGVzdC1vbmx5LWludGVybmFsLWp3dC1zaWduaW5nLWtleQ==",
        "notification.mail.enabled=true", "spring.mail.host=localhost", "notification.mail.from=no-reply@ieltspath.test",
        "notification.mail.frontend-base-url=https://learn.example.test",
        "notification.mail.api-base-url=https://api.example.test",
        "notification.mail.unsubscribe-secret=test-secret-with-enough-length"
})
class AiResultReportResolvedBrokerIntegrationTest {
    private static final String INBOX_QUEUE = AiResultReportResolvedTopology.QUEUE;
    private static final String MAIL_QUEUE = LearningMailTopology.AI_RESULT_REPORT_RESOLVED_QUEUE;
    private static final String NOTE = "Cô đã chấm lại: Task Response nên là 6.0 <b>không phải</b> 5.0 & \"tốt hơn\".";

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
    @Autowired LearningMailRepository learningMail;
    @Autowired DeadLetterReplayer replayer;
    @MockitoBean NoticePushBridge noticePush;
    @MockitoBean MailSender mailSender;
    @MockitoSpyBean NotificationRepository notifications;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM mail_deliveries");
        jdbc.update("DELETE FROM mail_daily_cap_reservations");
        // The queues live as long as the broker container, so what one test leaves behind must not reach the next.
        for (String queue : new String[] {INBOX_QUEUE, INBOX_QUEUE + ".retry", INBOX_QUEUE + ".dlq",
                MAIL_QUEUE, MAIL_QUEUE + ".retry", MAIL_QUEUE + ".dlq"}) {
            rabbit.execute(channel -> channel.queuePurge(queue));
        }
    }

    private AiResultReportResolvedV1 event(UUID learner, String subjectType, UUID attemptId, String status, String fault,
                                           int refunded) {
        return new AiResultReportResolvedV1(UUID.randomUUID(), UUID.randomUUID(), learner, subjectType, UUID.randomUUID(),
                attemptId, status, fault, refunded, NOTE, Instant.now());
    }

    /** Published the way Learning's relay does: JSON body, the event id as message id, the event type as routing key. */
    private void publish(AiResultReportResolvedV1 event) throws Exception {
        publish(json.writeValueAsBytes(event), event.eventId().toString());
    }

    private void publish(byte[] body, String messageId) {
        Message message = MessageBuilder.withBody(body).setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name()).setMessageId(messageId).build();
        rabbit.send(LearningMessaging.EXCHANGE, LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY, message);
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        return eventually(condition, 100);
    }

    private static boolean eventually(BooleanSupplier condition, int attempts) throws InterruptedException {
        for (int i = 0; i < attempts; i++) {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(100);
        }
        return false;
    }

    private int noticesOf(UUID learner) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id=?", Integer.class, learner);
    }

    private int mailsRecorded(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM mail_deliveries WHERE event_id=?", Integer.class, eventId);
    }

    /** A learner with an address, so the learning mail can reach them; the address is unique to the learner. */
    private String withContact(UUID learner) {
        String email = "learner-" + learner + "@example.test";
        learningMail.upsertContact(learner, email, "Nguyễn An", Instant.now());
        return email;
    }

    @Test
    void notificationDeclaresItsQueuesOnLearningsExchange() {
        for (String queue : new String[] {INBOX_QUEUE, INBOX_QUEUE + ".retry", INBOX_QUEUE + ".dlq",
                MAIL_QUEUE, MAIL_QUEUE + ".retry", MAIL_QUEUE + ".dlq"}) {
            assertNotNull(rabbit.execute(channel -> channel.queueDeclarePassive(queue)), queue + " is declared");
        }
        assertEquals("notification.ai-result-report-resolved.v1", INBOX_QUEUE);
        assertEquals("notification.learning-ai-result-report-resolved.v1", MAIL_QUEUE);
    }

    @Test
    void theThreeOutcomesBecomeInboxItemsWithTheExactTextAndDataAndArePushed() throws Exception {
        UUID learner = UUID.randomUUID(), attempt = UUID.randomUUID();
        var score = event(learner, "WRITING_SUBMISSION", null, "ACCEPTED", "SCORE", 3);
        var feedback = event(learner, "SPEAKING_SUBMISSION", null, "ACCEPTED", "FEEDBACK", 0);
        var dismissed = event(learner, "ASSESSMENT_ESSAY", attempt, "DISMISSED", null, 0);
        publish(score);
        publish(feedback);
        publish(dismissed);

        assertTrue(eventually(() -> noticesOf(learner) == 3), "the three notices were stored");

        assertItem(score, "AI chấm sai điểm, đã hoàn 3 point.");
        assertItem(feedback, "Nhận xét của AI chưa phù hợp.");
        assertItem(dismissed, "Kết quả AI được giữ nguyên.");
        assertEquals(attempt, jdbc.queryForObject("SELECT attempt_id FROM notifications WHERE id=?", UUID.class, dismissed.eventId()));
        assertNull(jdbc.queryForObject("SELECT attempt_id FROM notifications WHERE id=?", UUID.class, score.eventId()));

        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<Map<String, Object>> pushed = ArgumentCaptor.forClass((Class) Map.class);
        verify(noticePush, timeout(10_000).times(3)).pushToUser(eq(learner), pushed.capture());
        for (Map<String, Object> payload : pushed.getAllValues()) {
            assertEquals("learning.ai-result-report-resolved.v1", payload.get("eventType"));
            assertEquals("Giáo viên đã phản hồi báo cáo kết quả AI", payload.get("title"));
            assertNotNull(payload.get("body"));
            assertTrue(payload.get("data") instanceof Map<?, ?>, "the push carries the reported result");
        }
    }

    private void assertItem(AiResultReportResolvedV1 event, String expectedBody) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT recipient_id,actor_id,event_type,title,body,report_id,subject_type,subject_id
                FROM notifications WHERE id=?""", event.eventId());
        assertEquals(event.userId(), row.get("recipient_id"));
        assertEquals(event.userId(), row.get("actor_id"));
        assertEquals("learning.ai-result-report-resolved.v1", row.get("event_type"));
        assertEquals("Giáo viên đã phản hồi báo cáo kết quả AI", row.get("title"));
        assertEquals(expectedBody, row.get("body"));
        assertEquals(event.reportId(), row.get("report_id"));
        assertEquals(event.subjectType(), row.get("subject_type"));
        assertEquals(event.subjectId(), row.get("subject_id"));
        assertFalse(String.valueOf(row).contains("Task Response"), "the examiner's note is not kept in the inbox");
    }

    @Test
    void theLearnerGetsOneMailWithTheOutcomeTheNoteAndALinkToTheTestResult() throws Exception {
        UUID learner = UUID.randomUUID(), attempt = UUID.randomUUID();
        String email = withContact(learner);
        var event = event(learner, "ASSESSMENT_ESSAY", attempt, "ACCEPTED", "SCORE", 0);

        publish(event);

        ArgumentCaptor<RenderedMail> mail = ArgumentCaptor.forClass(RenderedMail.class);
        verify(mailSender, timeout(10_000)).send(eq(email), mail.capture());
        RenderedMail sent = mail.getValue();
        assertEquals("Giáo viên đã phản hồi báo cáo kết quả AI của bạn", sent.subject());
        String link = "https://learn.example.test/learn/results/" + attempt;
        assertTrue(sent.text().contains("AI chấm sai điểm."));
        assertFalse(sent.text().contains("đã hoàn"), "nothing was refunded");
        assertTrue(sent.text().contains(NOTE), "plain text keeps the note as written");
        assertTrue(sent.text().contains(link));
        assertTrue(sent.html().contains("href=\"" + link + "\""));
        assertTrue(sent.html().contains("&lt;b&gt;không phải&lt;/b&gt; 5.0 &amp; &quot;tốt hơn&quot;"), "the note is escaped in HTML");
        assertFalse(sent.html().contains("<b>không phải</b>"));
        assertTrue(sent.text().contains("https://api.example.test/mail/unsubscribe?token="));
        assertTrue(eventually(() -> mailsRecorded(event.eventId()) == 1), "the delivery is recorded");
        assertTrue(eventually(() -> noticesOf(learner) == 1), "the inbox item exists as well");
    }

    @Test
    void aLearnerWhoSwitchedLearningMailOffKeepsTheInboxItemButGetsNoMail() throws Exception {
        UUID silent = UUID.randomUUID(), sentinel = UUID.randomUUID();
        String silentEmail = withContact(silent);
        learningMail.setLearningEnabled(silent, false, Instant.now());
        String sentinelEmail = withContact(sentinel);
        var forSilent = event(silent, "WRITING_SUBMISSION", null, "ACCEPTED", "FEEDBACK", 2);
        var forSentinel = event(sentinel, "WRITING_SUBMISSION", null, "DISMISSED", null, 0);

        publish(forSilent);
        // The mail queue is read in order by one consumer: once the later learner's mail is out, the earlier event was handled.
        publish(forSentinel);

        verify(mailSender, timeout(10_000)).send(eq(sentinelEmail), any(RenderedMail.class));
        assertTrue(eventually(() -> noticesOf(silent) == 1), "the inbox item is stored");
        verify(mailSender, never()).send(eq(silentEmail), any(RenderedMail.class));
        assertEquals(0, mailsRecorded(forSilent.eventId()));
        assertNull(rabbit.receive(MAIL_QUEUE + ".dlq"), "a switched-off learner is not an error");
    }

    @Test
    void theSameEventDeliveredTwiceGivesOneInboxItemAndOneMail() throws Exception {
        UUID learner = UUID.randomUUID(), sentinel = UUID.randomUUID();
        String email = withContact(learner);
        String sentinelEmail = withContact(sentinel);
        var event = event(learner, "SPEAKING_SUBMISSION", null, "ACCEPTED", "SCORE", 5);
        var later = event(sentinel, "WRITING_SUBMISSION", null, "DISMISSED", null, 0);

        // The broker delivers at least once.
        publish(event);
        publish(event);
        publish(later);

        verify(mailSender, timeout(10_000)).send(eq(sentinelEmail), any(RenderedMail.class));
        assertTrue(eventually(() -> noticesOf(sentinel) == 1), "the later event was handled by the inbox consumer too");
        assertEquals(1, noticesOf(learner));
        verify(mailSender, times(1)).send(eq(email), any(RenderedMail.class));
        verify(noticePush, times(1)).pushToUser(eq(learner), any());
        assertEquals(1, mailsRecorded(event.eventId()));
        assertNull(rabbit.receive(INBOX_QUEUE + ".dlq"), "a duplicate is not an error");
        assertNull(rabbit.receive(MAIL_QUEUE + ".dlq"), "a duplicate is not an error");
    }

    @Test
    void aMessageThatCannotBeUsedIsDeadLetteredByBothConsumersAndNothingIsWritten() throws Exception {
        UUID learner = UUID.randomUUID();
        withContact(learner);

        publish("not json".getBytes(StandardCharsets.UTF_8), UUID.randomUUID().toString());
        assertNotNull(rabbit.receive(INBOX_QUEUE + ".dlq", 10_000), "the inbox consumer dead-letters an unreadable message");
        assertNotNull(rabbit.receive(MAIL_QUEUE + ".dlq", 10_000), "the mail consumer dead-letters an unreadable message");

        // Readable, but an accepted report that names no fault breaks the contract.
        var broken = event(learner, "WRITING_SUBMISSION", null, "ACCEPTED", null, 0);
        publish(broken);
        assertNotNull(rabbit.receive(INBOX_QUEUE + ".dlq", 10_000), "the inbox consumer dead-letters a contract break");
        assertNotNull(rabbit.receive(MAIL_QUEUE + ".dlq", 10_000), "the mail consumer dead-letters a contract break");

        // Readable and well formed, but its message id is not its event id.
        var forged = event(learner, "WRITING_SUBMISSION", null, "DISMISSED", null, 0);
        publish(json.writeValueAsBytes(forged), UUID.randomUUID().toString());
        assertNotNull(rabbit.receive(INBOX_QUEUE + ".dlq", 10_000), "a message id that is not the event id is dead-lettered");
        assertNotNull(rabbit.receive(MAIL_QUEUE + ".dlq", 10_000), "and no mail goes out for it");

        assertEquals(0, noticesOf(learner), "nothing was written to the inbox");
        assertEquals(0, mailsRecorded(broken.eventId()));
        assertEquals(0, mailsRecorded(forged.eventId()));
        verify(mailSender, never()).send(any(), any());
        verify(noticePush, never()).pushToUser(any(), any());
    }

    @Test
    void aReplayedDeadLetterReachesBothConsumersWithTheOriginalRoutingKeyAndIsHandledOnce() throws Exception {
        UUID learner = UUID.randomUUID();
        String email = withContact(learner);
        var event = event(learner, "WRITING_SUBMISSION", null, "ACCEPTED", "FEEDBACK", 2);
        // Parked on the dead-letter queues, as a failed delivery leaves it.
        for (String dlq : new String[] {INBOX_QUEUE + ".dlq", MAIL_QUEUE + ".dlq"}) {
            rabbit.send("", dlq, MessageBuilder.withBody(json.writeValueAsBytes(event))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON).setMessageId(event.eventId().toString()).build());
        }
        // The send is not confirmed, and replay only takes the messages the queue already reports.
        for (String dlq : new String[] {INBOX_QUEUE + ".dlq", MAIL_QUEUE + ".dlq"}) {
            assertTrue(eventually(() -> replayer.counts().stream()
                    .anyMatch(count -> count.deadLetterQueue().equals(dlq) && count.messages() == 1)),
                    dlq + " is listed with its message");
        }

        assertEquals(1, replayer.replay(INBOX_QUEUE + ".dlq", 10).moved());

        assertTrue(eventually(() -> noticesOf(learner) == 1), "the inbox consumer stored the replay");
        verify(mailSender, timeout(10_000)).send(eq(email), any(RenderedMail.class));
        // The mail dead-letter queue holds its own copy; replaying it finds the mail already sent.
        assertEquals(1, replayer.replay(MAIL_QUEUE + ".dlq", 10).moved());
        Thread.sleep(1500);
        assertEquals(1, noticesOf(learner));
        verify(mailSender, times(1)).send(eq(email), any(RenderedMail.class));
    }

    @Test
    void aTemporaryFailureOfTheDatabaseOrTheMailServerIsRetriedAndStillGivesOneItemAndOneMail() throws Exception {
        UUID learner = UUID.randomUUID();
        String email = withContact(learner);
        var event = event(learner, "WRITING_SUBMISSION", null, "ACCEPTED", "SCORE", 1);
        doThrow(new TransientDataAccessResourceException("temporary database outage"))
                .doCallRealMethod().when(notifications).insertIfAbsent(any(), any());
        doThrow(new IllegalStateException("smtp unavailable")).doNothing().when(mailSender).send(any(), any());

        publish(event);

        // Both consumers park the message on their retry queue for 30 seconds and take it again.
        verify(mailSender, timeout(60_000).times(2)).send(eq(email), any(RenderedMail.class));
        assertTrue(eventually(() -> noticesOf(learner) == 1, 600), "the inbox item is stored after the retry");
        verify(notifications, org.mockito.Mockito.atLeast(2)).insertIfAbsent(eq(event.eventId()), any(Notification.class));
        assertTrue(eventually(() -> mailsRecorded(event.eventId()) == 1), "the delivery is recorded once");
        Thread.sleep(1500);
        assertEquals(1, noticesOf(learner));
        verify(mailSender, times(2)).send(eq(email), any(RenderedMail.class));
    }
}
