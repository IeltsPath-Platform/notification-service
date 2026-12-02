package com.ieltspath.notification.infrastructure.push;

import com.ieltspath.notification.application.NotificationEventTypes;
import com.ieltspath.notification.domain.vo.Notification;
import com.ieltspath.notification.domain.vo.NotificationData;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class FcmPushPayloadTest {
    private static final UUID NOTIFICATION = UUID.randomUUID();
    private static final UUID LEARNER = UUID.randomUUID();
    private static final UUID REPORT = UUID.randomUUID();
    private static final UUID SUBJECT = UUID.randomUUID();
    private static final UUID ATTEMPT = UUID.randomUUID();

    @Test
    void aReportAnswerCarriesTheResultItOpens() {
        Notification notice = resolved(new NotificationData(REPORT, "WRITING_SUBMISSION", SUBJECT, null));

        Map<String, String> data = FcmPushSender.payload(notice);

        assertEquals(NOTIFICATION.toString(), data.get("notificationId"));
        assertEquals(NotificationEventTypes.AI_RESULT_REPORT_RESOLVED, data.get("eventType"));
        assertEquals(REPORT.toString(), data.get("reportId"));
        assertEquals("WRITING_SUBMISSION", data.get("subjectType"));
        assertEquals(SUBJECT.toString(), data.get("subjectId"));
        assertFalse(data.containsKey("attemptId"), "only an assessment essay has an attempt");
    }

    @Test
    void anAssessmentEssayAlsoCarriesItsAttempt() {
        Notification notice = resolved(new NotificationData(REPORT, "ASSESSMENT_ESSAY", SUBJECT, ATTEMPT));

        assertEquals(ATTEMPT.toString(), FcmPushSender.payload(notice).get("attemptId"));
    }

    @Test
    void otherNoticesCarryNoResultFields() {
        Notification notice = new Notification(NOTIFICATION, LEARNER, LEARNER, NotificationEventTypes.GRADING_COMPLETED,
                null, null, UUID.randomUUID(), Instant.now(), null);

        Map<String, String> data = FcmPushSender.payload(notice);

        assertFalse(data.containsKey("reportId"));
        assertFalse(data.containsKey("subjectType"));
        assertFalse(data.containsKey("subjectId"));
        assertFalse(data.containsKey("attemptId"));
        assertEquals(notice.gradingJobId().toString(), data.get("gradingJobId"));
    }

    private static Notification resolved(NotificationData data) {
        return new Notification(NOTIFICATION, LEARNER, LEARNER, NotificationEventTypes.AI_RESULT_REPORT_RESOLVED, null,
                null, null, Instant.now(), null, "Tiêu đề", "Nội dung", data);
    }
}
