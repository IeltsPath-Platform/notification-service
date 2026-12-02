package com.ieltspath.notification.api;

import com.ieltspath.commonsecurity.currentuser.CurrentUser;
import com.ieltspath.commonsecurity.currentuser.CurrentUserProvider;
import com.ieltspath.commonsecurity.role.CanonicalRoles;
import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.notification.api.exception.GlobalExceptionHandler;
import com.ieltspath.notification.application.EnqueueNotificationPushUseCase;
import com.ieltspath.notification.application.NotificationInboxUseCase;
import com.ieltspath.notification.application.NotificationPreferenceService;
import com.ieltspath.notification.application.RecordAiResultReportResolvedUseCase;
import com.ieltspath.notification.application.RecordGradingCompletedUseCase;
import com.ieltspath.events.assessment.GradingCompletedV1;
import com.ieltspath.notification.infrastructure.persistence.NotificationPreferenceRepositoryAdapter;
import com.ieltspath.notification.infrastructure.persistence.NotificationRepositoryAdapter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The examiner's answer is stored once against the real schema and the learner reads its text and the result it opens
 * in their own inbox, while older notification types keep their shape with the new fields empty.
 */
@Testcontainers(disabledWithoutDocker = true)
class AiResultReportResolvedInboxIntegrationTest {
    private static final String KEY = LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");

    static JdbcTemplate jdbc;
    static NotificationRepositoryAdapter repository;
    static NotificationPreferenceService preferences;
    static RecordAiResultReportResolvedUseCase record;

    @BeforeAll
    static void setupDatabase() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("filesystem:src/main/resources/db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        repository = new NotificationRepositoryAdapter(jdbc);
        preferences = new NotificationPreferenceService(new NotificationPreferenceRepositoryAdapter(jdbc));
        record = new RecordAiResultReportResolvedUseCase(repository, preferences, EnqueueNotificationPushUseCase.disabled());
    }

    @BeforeEach
    void cleanUp() {
        jdbc.execute("DELETE FROM notifications");
        jdbc.execute("DELETE FROM notification_preferences");
    }

    private MockMvc inboxOf(UUID callerId) {
        CurrentUserProvider users = mock(CurrentUserProvider.class);
        when(users.requireCurrentUser()).thenReturn(new CurrentUser(callerId, Set.of(CanonicalRoles.CUSTOMER)));
        var controller = new NotificationController(new NotificationInboxUseCase(repository), users, preferences);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private AiResultReportResolvedV1 resolved(UUID learner, String subjectType, UUID subjectId, UUID attemptId,
                                              String status, String fault, int refunded) {
        return new AiResultReportResolvedV1(UUID.randomUUID(), UUID.randomUUID(), learner, subjectType, subjectId,
                attemptId, status, fault, refunded, "Ghi chú của giám khảo", Instant.now());
    }

    private void store(AiResultReportResolvedV1 event) {
        assertTrue(record.execute(event, KEY, event.eventId().toString()).isPresent());
    }

    @Test
    void theThreeOutcomesShowTheirExactTextAndTheReportedResultInTheLearnersInbox() throws Exception {
        UUID learner = UUID.randomUUID(), attempt = UUID.randomUUID(), essay = UUID.randomUUID();
        UUID writing = UUID.randomUUID(), speaking = UUID.randomUUID();
        var score = resolved(learner, "WRITING_SUBMISSION", writing, null, "ACCEPTED", "SCORE", 3);
        var feedback = resolved(learner, "SPEAKING_SUBMISSION", speaking, null, "ACCEPTED", "FEEDBACK", 2);
        var dismissed = resolved(learner, "ASSESSMENT_ESSAY", essay, attempt, "DISMISSED", null, 0);
        store(score);
        store(feedback);
        store(dismissed);

        var result = inboxOf(learner).perform(get("/api/notifications"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
        String json = result.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        result.andExpect(jsonPath("$[?(@.data.reportId=='%s')].title".formatted(score.reportId())).value("Giáo viên đã phản hồi báo cáo kết quả AI"))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].body".formatted(score.reportId())).value("AI chấm sai điểm, đã hoàn 3 point."))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.subjectType".formatted(score.reportId())).value("WRITING_SUBMISSION"))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.subjectId".formatted(score.reportId())).value(writing.toString()))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.attemptId".formatted(score.reportId())).value((Object) null))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].body".formatted(feedback.reportId())).value("Nhận xét của AI chưa phù hợp, đã hoàn 2 point."))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.subjectType".formatted(feedback.reportId())).value("SPEAKING_SUBMISSION"))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].body".formatted(dismissed.reportId())).value("Kết quả AI được giữ nguyên."))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.subjectType".formatted(dismissed.reportId())).value("ASSESSMENT_ESSAY"))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.subjectId".formatted(dismissed.reportId())).value(essay.toString()))
                .andExpect(jsonPath("$[?(@.data.reportId=='%s')].data.attemptId".formatted(dismissed.reportId())).value(attempt.toString()))
                .andExpect(jsonPath("$[0].eventType").value("learning.ai-result-report-resolved.v1"))
                .andExpect(jsonPath("$[0].actorId").value(learner.toString()))
                .andExpect(jsonPath("$[0].postId").doesNotExist())
                .andExpect(jsonPath("$[0].readAt").doesNotExist());
        assertTrue(!json.contains("Ghi chú của giám khảo"), "the examiner's note is mailed, not kept in the inbox");
        inboxOf(learner).perform(get("/api/notifications/unread-count")).andExpect(jsonPath("$.count").value(3));
        inboxOf(UUID.randomUUID()).perform(get("/api/notifications")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void olderNotificationTypesKeepTheirShapeWithTheNewFieldsEmpty() throws Exception {
        UUID learner = UUID.randomUUID(), job = UUID.randomUUID();
        var completed = new GradingCompletedV1(UUID.randomUUID(), GradingCompletedV1.EVENT_TYPE, Instant.now(), learner, job,
                UUID.randomUUID(), "WRITING");
        new RecordGradingCompletedUseCase(repository).execute(completed, completed.eventType(), completed.eventId().toString());

        inboxOf(learner).perform(get("/api/notifications"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].eventType").value("assessment.grading-completed.v1"))
                .andExpect(jsonPath("$[0].gradingJobId").value(job.toString()))
                .andExpect(jsonPath("$[0].title").doesNotExist())
                .andExpect(jsonPath("$[0].body").doesNotExist())
                .andExpect(jsonPath("$[0].data").doesNotExist());
    }

    @Test
    void theLearnerCanReadAndDeleteTheItemLikeAnyOther() throws Exception {
        UUID learner = UUID.randomUUID();
        var event = resolved(learner, "WRITING_SUBMISSION", UUID.randomUUID(), null, "DISMISSED", null, 0);
        store(event);

        inboxOf(learner).perform(put("/api/notifications/{id}/read", event.eventId())).andExpect(status().isOk());
        inboxOf(learner).perform(get("/api/notifications/unread-count")).andExpect(jsonPath("$.count").value(0));
        inboxOf(learner).perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/notifications/{id}", event.eventId())).andExpect(status().isNoContent());
        inboxOf(learner).perform(get("/api/notifications")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void theSameEventDeliveredTwiceNotifiesOnce() {
        UUID learner = UUID.randomUUID();
        var event = resolved(learner, "WRITING_SUBMISSION", UUID.randomUUID(), null, "ACCEPTED", "SCORE", 1);

        assertTrue(record.execute(event, KEY, event.eventId().toString()).isPresent());
        assertTrue(record.execute(event, KEY, event.eventId().toString()).isEmpty());

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id=?", Integer.class, learner));
    }

    @Test
    void aLearnerWhoSwitchedTheTypeOffGetsNoInboxItemAndCanSwitchItOnAgain() {
        UUID learner = UUID.randomUUID();
        preferences.update(learner, "learning.ai-result-report-resolved.v1", false);
        var first = resolved(learner, "WRITING_SUBMISSION", UUID.randomUUID(), null, "DISMISSED", null, 0);
        assertTrue(record.execute(first, KEY, first.eventId().toString()).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id=?", Integer.class, learner));

        preferences.update(learner, "learning.ai-result-report-resolved.v1", true);
        var second = resolved(learner, "WRITING_SUBMISSION", UUID.randomUUID(), null, "DISMISSED", null, 0);
        assertTrue(record.execute(second, KEY, second.eventId().toString()).isPresent());
    }

    @Test
    void theTypeIsListedInTheLearnersPreferencesOnByDefault() throws Exception {
        inboxOf(UUID.randomUUID()).perform(get("/api/notifications/preferences"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.eventType=='learning.ai-result-report-resolved.v1')].enabled").value(true));
    }
}
