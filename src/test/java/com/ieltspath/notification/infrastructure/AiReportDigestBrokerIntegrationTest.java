package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.learning.AiResultReportCreatedV1;
import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.notification.application.AiReportDigestUseCase;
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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The examiners' digest of learners' reports of AI results, against a real broker and database: Learning's created and
 * resolved events reach the alert table, and a run mails every examiner once per hour (new reports) or once per day (only
 * overdue ones). The examiner list is the only thing stood in for.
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
class AiReportDigestBrokerIntegrationTest {
    private static final String CREATED_QUEUE = LearningMailTopology.AI_RESULT_REPORT_CREATED_QUEUE;
    private static final String RESOLVED_MAIL_QUEUE = LearningMailTopology.AI_RESULT_REPORT_RESOLVED_QUEUE;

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
    @Autowired AiReportDigestUseCase digest;
    @MockitoBean ExaminerRoster roster;
    @MockitoBean MailSender mailSender;
    @MockitoBean NoticePushBridge noticePush;

    private final UUID lan = UUID.randomUUID();
    private final UUID minh = UUID.randomUUID();

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM ai_report_alerts");
        jdbc.update("DELETE FROM mail_deliveries");
        jdbc.update("DELETE FROM mail_daily_cap_reservations");
        jdbc.update("DELETE FROM notifications");
        for (String queue : new String[] {CREATED_QUEUE, CREATED_QUEUE + ".retry", CREATED_QUEUE + ".dlq",
                RESOLVED_MAIL_QUEUE, RESOLVED_MAIL_QUEUE + ".retry", RESOLVED_MAIL_QUEUE + ".dlq"}) {
            rabbit.execute(channel -> channel.queuePurge(queue));
        }
        learningMail.upsertContact(lan, "lan-" + lan + "@example.test", "Cô Lan", Instant.now());
        learningMail.upsertContact(minh, "minh-" + minh + "@example.test", "Thầy Minh", Instant.now());
        when(roster.activeExaminerIds()).thenReturn(List.of(lan, minh));
        clearInvocations(mailSender);
    }

    private AiResultReportCreatedV1 created(String subjectType, String reason, Instant createdAt, Duration dueIn) {
        return new AiResultReportCreatedV1(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), subjectType, reason,
                createdAt, createdAt.plus(dueIn));
    }

    /** Published the way Learning's relay does: JSON body, the event id as message id, the event type as routing key. */
    private void publish(Object event, UUID eventId, String routingKey) throws Exception {
        Message message = MessageBuilder.withBody(json.writeValueAsBytes(event))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON).setContentEncoding(StandardCharsets.UTF_8.name())
                .setMessageId(eventId.toString()).build();
        rabbit.send(LearningMessaging.EXCHANGE, routingKey, message);
    }

    private void publishCreated(AiResultReportCreatedV1 event) throws Exception {
        publish(event, event.eventId(), LearningMessaging.AI_RESULT_REPORT_CREATED_ROUTING_KEY);
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(100);
        }
        return false;
    }

    private int alerts(String where, Object... args) {
        return jdbc.queryForObject("SELECT count(*) FROM ai_report_alerts WHERE " + where, Integer.class, args);
    }

    private List<RenderedMail> mailsTo(UUID examiner, int expected) {
        ArgumentCaptor<RenderedMail> mail = ArgumentCaptor.forClass(RenderedMail.class);
        String address = (examiner.equals(lan) ? "lan-" : "minh-") + examiner + "@example.test";
        verify(mailSender, org.mockito.Mockito.times(expected)).send(eq(address), mail.capture());
        return mail.getAllValues();
    }

    @Test
    void notificationDeclaresTheCreatedQueueOnLearningsExchange() {
        for (String queue : new String[] {CREATED_QUEUE, CREATED_QUEUE + ".retry", CREATED_QUEUE + ".dlq"}) {
            assertNotNull(rabbit.execute(channel -> channel.queueDeclarePassive(queue)), queue + " is declared");
        }
        assertEquals("notification.learning-ai-result-report-created.v1", CREATED_QUEUE);
    }

    @Test
    void aNewReportIsKeptOnceAndClosedByItsDecision() throws Exception {
        var event = created("WRITING_SUBMISSION", "WRONG_SCORE", Instant.now(), Duration.ofHours(72));

        publishCreated(event);
        publishCreated(event);

        assertTrue(eventually(() -> alerts("report_id = ? AND resolved_at IS NULL", event.reportId()) == 1));
        assertEquals("WRITING_SUBMISSION", jdbc.queryForObject(
                "SELECT subject_type FROM ai_report_alerts WHERE report_id = ?", String.class, event.reportId()));

        var resolved = new AiResultReportResolvedV1(UUID.randomUUID(), event.reportId(), event.userId(),
                "WRITING_SUBMISSION", UUID.randomUUID(), null, "DISMISSED", null, 0, "Điểm phù hợp", Instant.now());
        publish(resolved, resolved.eventId(), LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY);

        assertTrue(eventually(() -> alerts("report_id = ? AND resolved_at IS NOT NULL", event.reportId()) == 1));
        assertEquals(1, alerts("report_id = ?", event.reportId()));
    }

    @Test
    void aCreatedEventThatBreaksItsContractIsDeadLetteredAndNothingIsKept() throws Exception {
        var event = created("WRITING_SUBMISSION", "WRONG_SCORE", Instant.now(), Duration.ofHours(72));
        publish(event, UUID.randomUUID(), LearningMessaging.AI_RESULT_REPORT_CREATED_ROUTING_KEY);
        var unknownKind = created("ESSAY", "WRONG_SCORE", Instant.now(), Duration.ofHours(72));
        publishCreated(unknownKind);

        assertTrue(eventually(() -> {
            Long dead = rabbit.execute(channel -> (long) channel.messageCount(CREATED_QUEUE + ".dlq"));
            return dead != null && dead == 2;
        }), "both are dead-lettered");
        assertEquals(0, alerts("TRUE"));
    }

    @Test
    void everyExaminerGetsOneDigestOfTheNewReportsOldestFirstAndTheNextRunSendsNothingNew() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var older = created("SPEAKING_SUBMISSION", "WRONG_FEEDBACK", now.minus(Duration.ofHours(3)), Duration.ofHours(72));
        var newer = created("ASSESSMENT_ESSAY", "OFFENSIVE", now.minus(Duration.ofMinutes(20)), Duration.ofHours(72));
        var decided = created("WRITING_SUBMISSION", "OTHER", now.minus(Duration.ofHours(1)), Duration.ofHours(72));
        publishCreated(newer);
        publishCreated(older);
        publishCreated(decided);
        assertTrue(eventually(() -> alerts("TRUE") == 3));
        var resolved = new AiResultReportResolvedV1(UUID.randomUUID(), decided.reportId(), decided.userId(),
                "WRITING_SUBMISSION", UUID.randomUUID(), null, "ACCEPTED", "FEEDBACK", 0, "Đã xem", now);
        publish(resolved, resolved.eventId(), LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY);
        assertTrue(eventually(() -> alerts("resolved_at IS NOT NULL") == 1));

        assertEquals(2, digest.flush(now));

        for (UUID examiner : List.of(lan, minh)) {
            RenderedMail mail = mailsTo(examiner, 1).getFirst();
            assertEquals("Báo cáo kết quả AI đang chờ giám khảo", mail.subject());
            assertTrue(mail.text().contains("Có 2 báo cáo kết quả AI mới cần xem"), mail.text());
            int speaking = mail.text().indexOf("Speaking · Nhận xét chưa đúng · 3 giờ trước");
            int test = mail.text().indexOf("Bài thi · Nội dung không phù hợp · 20 phút trước");
            assertTrue(speaking >= 0 && test > speaking, "oldest first: " + mail.text());
            assertFalse(mail.text().contains("· Khác ·"), "a decided report is not listed");
            assertFalse(mail.text().contains("quá hạn"), "nothing is overdue");
            assertTrue(mail.text().contains("https://learn.example.test/examiner/work-items"));
            assertTrue(mail.text().contains("https://api.example.test/mail/unsubscribe?token="));
        }
        assertEquals(2, alerts("digested_at IS NOT NULL"));

        clearInvocations(mailSender);
        assertEquals(0, digest.flush(now.plus(Duration.ofMinutes(61))));
        verify(mailSender, never()).send(any(), any());
    }

    @Test
    void overdueReportsAloneSendOneReminderADayAndNewOnesStillGoOutThatDay() throws Exception {
        // 10:05 in Vietnam, so an hour later is still the same day for the daily reminder.
        Instant now = Instant.parse("2026-12-10T03:05:00Z");
        var late = created("WRITING_SUBMISSION", "WRONG_SCORE", now.minus(Duration.ofHours(80)), Duration.ofHours(72));
        publishCreated(late);
        assertTrue(eventually(() -> alerts("TRUE") == 1));
        jdbc.update("UPDATE ai_report_alerts SET digested_at = ?", java.sql.Timestamp.from(now.minus(Duration.ofHours(79))));

        assertEquals(2, digest.flush(now));
        RenderedMail reminder = mailsTo(lan, 1).getFirst();
        assertTrue(reminder.text().contains("1 báo cáo đã quá hạn phản hồi."), reminder.text());
        assertFalse(reminder.text().contains("mới cần xem"));

        clearInvocations(mailSender);
        assertEquals(0, digest.flush(now.plus(Duration.ofHours(1))), "one reminder a day");

        var fresh = created("SPEAKING_SUBMISSION", "WRONG_SCORE", now.plus(Duration.ofMinutes(70)), Duration.ofHours(72));
        publishCreated(fresh);
        assertTrue(eventually(() -> alerts("TRUE") == 2));
        assertEquals(2, digest.flush(now.plus(Duration.ofHours(2))));
        RenderedMail next = mailsTo(minh, 1).getFirst();
        assertTrue(next.text().contains("Có 1 báo cáo kết quả AI mới cần xem"));
        assertTrue(next.text().contains("1 báo cáo đã quá hạn phản hồi."));
    }

    @Test
    void withoutTheExaminerListNoMailGoesOutAndTheReportsWaitForTheNextRun() throws Exception {
        var event = created("WRITING_SUBMISSION", "WRONG_SCORE", Instant.now(), Duration.ofHours(72));
        publishCreated(event);
        assertTrue(eventually(() -> alerts("TRUE") == 1));
        when(roster.activeExaminerIds()).thenThrow(new IllegalStateException("user-service down"));

        assertEquals(0, digest.flush(Instant.now()));

        verify(mailSender, never()).send(any(), any());
        assertEquals(1, alerts("digested_at IS NULL"));
        org.mockito.Mockito.doReturn(List.of(lan)).when(roster).activeExaminerIds();
        assertEquals(1, digest.flush(Instant.now()));
        assertEquals(0, alerts("digested_at IS NULL"));
    }

    @Test
    void anExaminerWhoSwitchedLearningMailOffGetsNoDigestWhileTheOthersDo() throws Exception {
        learningMail.setLearningEnabled(minh, false, Instant.now());
        publishCreated(created("WRITING_SUBMISSION", "WRONG_SCORE", Instant.now(), Duration.ofHours(72)));
        assertTrue(eventually(() -> alerts("TRUE") == 1));

        assertEquals(1, digest.flush(Instant.now()));

        mailsTo(lan, 1);
        verify(mailSender, never()).send(eq("minh-" + minh + "@example.test"), any());
    }
}
