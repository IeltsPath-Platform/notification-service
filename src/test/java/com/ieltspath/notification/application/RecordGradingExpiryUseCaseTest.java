package com.ieltspath.notification.application;

import com.ieltspath.events.assessment.GradingExpiryV1;
import com.ieltspath.notification.domain.repository.NotificationRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RecordGradingExpiryUseCaseTest {
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final RecordGradingExpiryUseCase useCase = new RecordGradingExpiryUseCase(notifications);
    private final GradingExpiryV1 event = new GradingExpiryV1(UUID.randomUUID(), GradingExpiryV1.EVENT_TYPE,
            Instant.parse("2026-10-31T09:10:00Z"), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "WRITING");

    @Test
    void theLearnerGetsANoticeThatPointsAtTheJob() {
        when(notifications.insertIfAbsent(any(), any())).thenReturn(true);

        var stored = useCase.execute(event, GradingExpiryV1.EVENT_TYPE, event.eventId().toString()).orElseThrow();

        assertEquals(NotificationEventTypes.GRADING_CANCELLED, stored.eventType());
        assertEquals(event.learnerId(), stored.recipientId());
        assertEquals(event.examinerId(), stored.actorId());
        assertEquals(event.gradingJobId(), stored.gradingJobId());
    }

    @Test
    void aRepeatedEventStoresNothingNew() {
        when(notifications.insertIfAbsent(any(), any())).thenReturn(false);

        assertTrue(useCase.execute(event, GradingExpiryV1.EVENT_TYPE, event.eventId().toString()).isEmpty());
    }

    @Test
    void aPoolExpiryUsesTheLearnerAsActorAndStoresOnlyOnce() {
        var pool = new GradingExpiryV1(event.eventId(), event.eventType(), event.occurredAt(), event.learnerId(), null,
                event.gradingJobId(), event.submissionId(), "SPEAKING");
        when(notifications.insertIfAbsent(any(), any())).thenReturn(true, false);
        var stored = useCase.execute(pool, pool.eventType(), pool.eventId().toString()).orElseThrow();
        assertEquals(pool.learnerId(), stored.actorId());
        assertEquals(pool.learnerId(), stored.recipientId());
        assertTrue(useCase.execute(pool, pool.eventType(), pool.eventId().toString()).isEmpty());
    }

    @Test
    void anEventThatBreaksTheContractIsRefusedAndNothingIsStored() {
        String id = event.eventId().toString();
        String type = GradingExpiryV1.EVENT_TYPE;
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(null, type, id));
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(event, "assessment.completed.v2", id));
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(event, type, UUID.randomUUID().toString()));
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(
                new GradingExpiryV1(event.eventId(), "other", event.occurredAt(), event.learnerId(), event.examinerId(),
                        event.gradingJobId(), event.submissionId(), "WRITING"), type, id));
        assertThrows(IllegalArgumentException.class, () -> useCase.execute(
                new GradingExpiryV1(event.eventId(), type, event.occurredAt(), null, event.examinerId(),
                        event.gradingJobId(), event.submissionId(), "WRITING"), type, id));
        verifyNoInteractions(notifications);
    }
}
