package com.ieltspath.notification.application;

import com.ieltspath.events.assessment.AssessmentCompletedV2;
import com.ieltspath.events.assessment.AssessmentMessaging;
import com.ieltspath.notification.domain.repository.NotificationRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecordAssessmentResultReadyUseCaseTest {
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
    private final RecordAssessmentResultReadyUseCase useCase = new RecordAssessmentResultReadyUseCase(
            notifications, preferences, EnqueueNotificationPushUseCase.disabled());
    private final UUID user = UUID.randomUUID();
    private final AssessmentCompletedV2 event = event("PLACEMENT", 1);

    private AssessmentCompletedV2 event(String assessmentType, int version) {
        return new AssessmentCompletedV2(UUID.randomUUID(), AssessmentCompletedV2.EVENT_TYPE, Instant.now(),
                AssessmentCompletedV2.SOURCE, new AssessmentCompletedV2.Data(user, null, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), version, assessmentType, "COMPLETED", Instant.now(), null, List.of()));
    }

    @Test
    void storesFirstPlacementAndMockResultsWhenEnabled() {
        when(preferences.isEnabled(user, NotificationEventTypes.RESULT_READY)).thenReturn(true);
        when(notifications.insertIfAbsent(any(), any())).thenReturn(true);
        assertTrue(useCase.execute(event, AssessmentMessaging.COMPLETED_ROUTING_KEY, event.eventId().toString()).isPresent());

        var mockResult = event("MOCK", 1);
        assertTrue(useCase.execute(mockResult, AssessmentMessaging.COMPLETED_ROUTING_KEY, mockResult.eventId().toString()).isPresent());
    }

    @Test
    void skipsRegradesOtherAssessmentTypesAndDisabledPreferences() {
        var regrade = event("MOCK", 2);
        assertTrue(useCase.execute(regrade, AssessmentMessaging.COMPLETED_ROUTING_KEY, regrade.eventId().toString()).isEmpty());
        var other = event("COURSE_FINAL", 1);
        assertTrue(useCase.execute(other, AssessmentMessaging.COMPLETED_ROUTING_KEY, other.eventId().toString()).isEmpty());
        when(preferences.isEnabled(user, NotificationEventTypes.RESULT_READY)).thenReturn(false);
        assertTrue(useCase.execute(event, AssessmentMessaging.COMPLETED_ROUTING_KEY, event.eventId().toString()).isEmpty());
        verify(notifications, never()).insertIfAbsent(any(), any());
    }

    @Test
    void aPlacementIsAnnouncedWhenAnExaminerTakesOverAndAgainWhenItHasEverySkill() {
        when(preferences.isEnabled(user, NotificationEventTypes.RESULT_READY)).thenReturn(true);
        when(notifications.insertIfAbsent(any(), any())).thenReturn(true);
        UUID attempt = UUID.randomUUID();
        var waiting = placement(attempt, 1, true);
        var handedOver = useCase.execute(waiting, AssessmentMessaging.COMPLETED_ROUTING_KEY, waiting.eventId().toString()).orElseThrow();
        assertEquals(NotificationEventTypes.RESULT_AWAITING_EXAMINER, handedOver.eventType());
        assertEquals("Bài test đầu vào đang chờ giáo viên chấm", handedOver.title());
        assertEquals("AI chưa chấm được một phần bài test đầu vào nên phần đó đã được chuyển cho giáo viên. "
                + "Bạn sẽ được báo khi có đủ kết quả.", handedOver.body());
        assertEquals(attempt, handedOver.data().attemptId());
        assertFalse(ResultReadyRule.announces(waiting.data()), "the mail follows this rule, so none is sent yet");
        var oneSkillLeft = placement(attempt, 2, true);
        assertTrue(useCase.execute(oneSkillLeft, AssessmentMessaging.COMPLETED_ROUTING_KEY, oneSkillLeft.eventId().toString()).isEmpty());

        var complete = placement(attempt, 3, null);
        var notice = useCase.execute(complete, AssessmentMessaging.COMPLETED_ROUTING_KEY, complete.eventId().toString());
        assertTrue(notice.isPresent());
        assertEquals(NotificationEventTypes.RESULT_READY, notice.get().eventType());
        assertEquals(attempt, notice.get().data().attemptId());
        assertEquals("PLACEMENT", notice.get().data().subjectType());
        assertEquals("/learn/placement/results/" + attempt, ResultReadyRule.resultPath(complete.data()));
    }

    @Test
    void namesTheTestAndItsBandInTheNotice() {
        when(preferences.isEnabled(user, NotificationEventTypes.RESULT_READY)).thenReturn(true);
        when(notifications.insertIfAbsent(any(), any())).thenReturn(true);
        var mock = new AssessmentCompletedV2(UUID.randomUUID(), AssessmentCompletedV2.EVENT_TYPE, Instant.now(),
                AssessmentCompletedV2.SOURCE, new AssessmentCompletedV2.Data(user, null, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), 1, "MOCK", "COMPLETED", Instant.now(), new java.math.BigDecimal("6"),
                List.of(), null, Instant.now(), "  IELTS   Mock Test 3 "));

        var notice = useCase.execute(mock, AssessmentMessaging.COMPLETED_ROUTING_KEY, mock.eventId().toString()).orElseThrow();

        assertEquals("Đã có kết quả bài thi thử", notice.title());
        assertEquals("Kết quả bài thi thử \u201CIELTS Mock Test 3\u201D đã có: band 6.0.", notice.body());
    }

    @Test
    void aResultWithoutTitleOrBandStillSaysWhichKindOfTest() {
        var placement = ResultReadyCopy.of(placement(UUID.randomUUID(), 1, null).data());
        assertEquals("Đã có kết quả bài test đầu vào", placement.title());
        assertEquals("Kết quả bài test đầu vào đã đủ 4 kỹ năng.", placement.body());
        assertEquals("Kết quả bài thi thử đã có.", ResultReadyCopy.of(event("MOCK", 1).data()).body());
    }

    private AssessmentCompletedV2 placement(UUID attempt, int version, Boolean partial) {
        return new AssessmentCompletedV2(UUID.randomUUID(), AssessmentCompletedV2.EVENT_TYPE, Instant.now(),
                AssessmentCompletedV2.SOURCE, new AssessmentCompletedV2.Data(user, null, UUID.randomUUID(), attempt,
                UUID.randomUUID(), version, "PLACEMENT", "COMPLETED", Instant.now(), null, List.of(), partial));
    }

    @Test
    void rejectsMessagesThatBreakTheEventContract() {
        assertThrows(IllegalArgumentException.class,
                () -> useCase.execute(event, "assessment.other.v2", event.eventId().toString()));
        assertThrows(IllegalArgumentException.class,
                () -> useCase.execute(event, event.eventType(), UUID.randomUUID().toString()));
    }
}
