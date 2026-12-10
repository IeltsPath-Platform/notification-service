package com.ieltspath.notification.application;

import com.ieltspath.events.assessment.GradingExpiryV1;
import com.ieltspath.notification.domain.repository.NotificationRepository;
import com.ieltspath.notification.domain.vo.Notification;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Turns "the review nobody graded was closed" into a stored notification for the learner. Delivery is at-least-once, so the
 * source event id makes the insert idempotent. The notice tells the learner their grading fee is back, so it is not subject to the
 * community notification preferences.
 */
@Service
public class RecordGradingExpiryUseCase {
    private final NotificationRepository notifications;
    private final EnqueueNotificationPushUseCase enqueuePush;

    @Autowired
    public RecordGradingExpiryUseCase(NotificationRepository notifications, EnqueueNotificationPushUseCase enqueuePush) {
        this.notifications = notifications;
        this.enqueuePush = enqueuePush;
    }

    public RecordGradingExpiryUseCase(NotificationRepository notifications) {
        this(notifications, EnqueueNotificationPushUseCase.disabled());
    }

    /**
     * @param routingKey the routing key the message arrived with; must equal the event type
     * @param messageId  the broker message id; must equal the event id
     * @return the stored notification, or empty when it was a duplicate
     * @throws IllegalArgumentException when the event breaks the published contract
     */
    @Transactional
    public Optional<Notification> execute(GradingExpiryV1 event, String routingKey, String messageId) {
        if (event == null || event.eventId() == null || event.learnerId() == null
                || event.gradingJobId() == null || event.occurredAt() == null
                || !GradingExpiryV1.EVENT_TYPE.equals(event.eventType()) || !event.eventType().equals(routingKey)
                || !event.eventId().toString().equals(messageId)) {
            throw new IllegalArgumentException("Unsupported grading expiry event");
        }
        var actor = event.examinerId() == null ? event.learnerId() : event.examinerId();
        var notification = new Notification(event.eventId(), actor, event.learnerId(),
                NotificationEventTypes.GRADING_CANCELLED,
                null, null, event.gradingJobId(), event.occurredAt(), null);
        if (!notifications.insertIfAbsent(event.eventId(), notification)) return Optional.empty();
        enqueuePush.execute(notification);
        return Optional.of(notification);
    }
}
