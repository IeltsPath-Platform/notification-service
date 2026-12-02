package com.ieltspath.notification.application;

import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.notification.domain.repository.NotificationRepository;
import com.ieltspath.notification.domain.vo.Notification;
import com.ieltspath.notification.domain.vo.NotificationData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What the learner reads in the inbox for each outcome, and which events the use case refuses. */
class RecordAiResultReportResolvedUseCaseTest {
    private static final String KEY = LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY;
    private static final Instant RESOLVED_AT = Instant.parse("2026-12-02T09:30:00Z");

    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
    private final EnqueueNotificationPushUseCase push = mock(EnqueueNotificationPushUseCase.class);
    private final RecordAiResultReportResolvedUseCase useCase =
            new RecordAiResultReportResolvedUseCase(notifications, preferences, push);

    private final UUID learner = UUID.randomUUID();
    private final UUID reportId = UUID.randomUUID();
    private final UUID subjectId = UUID.randomUUID();

    @BeforeEach
    void learnerWantsTheNotice() {
        when(preferences.isEnabled(learner, NotificationEventTypes.AI_RESULT_REPORT_RESOLVED)).thenReturn(true);
        when(notifications.insertIfAbsent(any(), any())).thenReturn(true);
    }

    private AiResultReportResolvedV1 event(String subjectType, UUID attemptId, String status, String fault, int refunded) {
        return new AiResultReportResolvedV1(UUID.randomUUID(), reportId, learner, subjectType, subjectId, attemptId,
                status, fault, refunded, "Ghi chú của giám khảo", RESOLVED_AT);
    }

    private Notification run(AiResultReportResolvedV1 event) {
        return useCase.execute(event, KEY, event.eventId().toString()).orElseThrow();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ACCEPTED|SCORE|3|AI chấm sai điểm, đã hoàn 3 point.",
            "ACCEPTED|SCORE|0|AI chấm sai điểm.",
            "ACCEPTED|FEEDBACK|3|Nhận xét của AI chưa phù hợp, đã hoàn 3 point.",
            "ACCEPTED|FEEDBACK|0|Nhận xét của AI chưa phù hợp.",
    })
    void anAcceptedReportSaysWhichPartWasWrongAndTheRefundOnlyWhenPointsCameBack(String status, String fault, int refunded,
                                                                                 String expectedBody) {
        Notification notice = run(event("WRITING_SUBMISSION", null, status, fault, refunded));

        assertEquals("Giáo viên đã phản hồi báo cáo kết quả AI", notice.title());
        assertEquals(expectedBody, notice.body());
    }

    @Test
    void aDismissedReportSaysTheResultStays() {
        Notification notice = run(event("SPEAKING_SUBMISSION", null, "DISMISSED", null, 0));

        assertEquals("Giáo viên đã phản hồi báo cáo kết quả AI", notice.title());
        assertEquals("Kết quả AI được giữ nguyên.", notice.body());
    }

    @Test
    void theNoticeIsForTheLearnerCarriesTheReportedResultAndIsPushed() {
        UUID attempt = UUID.randomUUID();
        var event = event("ASSESSMENT_ESSAY", attempt, "ACCEPTED", "SCORE", 0);

        Notification notice = run(event);

        assertEquals(event.eventId(), notice.id());
        assertEquals(learner, notice.recipientId());
        assertEquals(learner, notice.actorId());
        assertEquals(NotificationEventTypes.AI_RESULT_REPORT_RESOLVED, notice.eventType());
        assertEquals(RESOLVED_AT, notice.createdAt());
        assertEquals(new NotificationData(reportId, "ASSESSMENT_ESSAY", subjectId, attempt), notice.data());
        verify(notifications).insertIfAbsent(eq(event.eventId()), eq(notice));
        verify(push).execute(notice);
    }

    @Test
    void theExaminersNoteIsNotStoredInTheInboxItem() {
        Notification notice = run(event("WRITING_SUBMISSION", null, "ACCEPTED", "FEEDBACK", 2));

        assertTrue(!notice.title().contains("Ghi chú") && !notice.body().contains("Ghi chú"));
        assertNull(notice.postId());
        assertNull(notice.commentId());
        assertNull(notice.gradingJobId());
    }

    @Test
    void aRepeatedEventAddsNothingAndIsNotPushedAgain() {
        var event = event("WRITING_SUBMISSION", null, "DISMISSED", null, 0);
        when(notifications.insertIfAbsent(any(), any())).thenReturn(false);

        assertTrue(useCase.execute(event, KEY, event.eventId().toString()).isEmpty());

        verify(push, never()).execute(any());
    }

    @Test
    void aLearnerWhoSwitchedTheTypeOffGetsNoInboxItem() {
        when(preferences.isEnabled(learner, NotificationEventTypes.AI_RESULT_REPORT_RESOLVED)).thenReturn(false);
        var event = event("WRITING_SUBMISSION", null, "DISMISSED", null, 0);

        assertTrue(useCase.execute(event, KEY, event.eventId().toString()).isEmpty());

        verifyNoInteractions(push);
        verify(notifications, never()).insertIfAbsent(any(), any());
    }

    @Test
    void eventsThatBreakTheContractAreRefused() {
        var ok = event("WRITING_SUBMISSION", null, "ACCEPTED", "SCORE", 1);
        String id = ok.eventId().toString();

        assertThrows(IllegalArgumentException.class, () -> useCase.execute(null, KEY, id));
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(ok, "another.routing.key", id), "routing key");
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(ok, KEY, UUID.randomUUID().toString()), "message id");
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(ok, KEY, null), "message id");
        for (var broken : new AiResultReportResolvedV1[] {
                event("OTHER_SUBJECT", null, "ACCEPTED", "SCORE", 1),
                event("WRITING_SUBMISSION", null, "PENDING", null, 0),
                event("WRITING_SUBMISSION", null, "ACCEPTED", null, 0),
                event("WRITING_SUBMISSION", null, "ACCEPTED", "OTHER", 0),
                event("WRITING_SUBMISSION", null, "DISMISSED", "SCORE", 0),
                event("WRITING_SUBMISSION", null, "ACCEPTED", "SCORE", -1),
                new AiResultReportResolvedV1(UUID.randomUUID(), reportId, null, "WRITING_SUBMISSION", subjectId, null,
                        "DISMISSED", null, 0, null, RESOLVED_AT),
                new AiResultReportResolvedV1(UUID.randomUUID(), reportId, learner, "WRITING_SUBMISSION", subjectId, null,
                        "DISMISSED", null, 0, null, null),
        }) {
            assertThrows(IllegalArgumentException.class,
                    () -> useCase.execute(broken, KEY, broken.eventId().toString()), broken.toString());
        }
        verifyNoInteractions(push);
        verify(notifications, never()).insertIfAbsent(any(), any());
    }
}
