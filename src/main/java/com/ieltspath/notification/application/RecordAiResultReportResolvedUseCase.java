package com.ieltspath.notification.application;

import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.notification.domain.repository.NotificationRepository;
import com.ieltspath.notification.domain.vo.Notification;
import com.ieltspath.notification.domain.vo.NotificationData;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Tells the learner in their inbox that an examiner answered their report of an AI result. */
@Service
public class RecordAiResultReportResolvedUseCase {
    private final NotificationRepository notifications;
    private final NotificationPreferenceService preferences;
    private final EnqueueNotificationPushUseCase enqueuePush;

    public RecordAiResultReportResolvedUseCase(NotificationRepository notifications,
                                               NotificationPreferenceService preferences,
                                               EnqueueNotificationPushUseCase enqueuePush) {
        this.notifications = notifications;
        this.preferences = preferences;
        this.enqueuePush = enqueuePush;
    }

    /**
     * Stores one notice per event id. Empty when the learner switched this type off, or when the event was already
     * recorded (or the learner is deleted), so the caller pushes only what was newly stored.
     *
     * @throws IllegalArgumentException when the event, its routing key or its message id break the contract
     */
    @Transactional
    public Optional<Notification> execute(AiResultReportResolvedV1 event, String routingKey, String messageId) {
        AiResultReportNotice.require(event);
        if (!LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY.equals(routingKey)
                || !event.eventId().toString().equals(messageId)) {
            throw new IllegalArgumentException("Unsupported AI result report resolved event");
        }
        if (!preferences.isEnabled(event.userId(), NotificationEventTypes.AI_RESULT_REPORT_RESOLVED)) return Optional.empty();
        var notice = new Notification(event.eventId(), event.userId(), event.userId(),
                NotificationEventTypes.AI_RESULT_REPORT_RESOLVED, null, null, null, event.resolvedAt(), null,
                AiResultReportNotice.TITLE, AiResultReportNotice.body(event),
                new NotificationData(event.reportId(), event.subjectType(), event.subjectId(), event.attemptId()));
        if (!notifications.insertIfAbsent(event.eventId(), notice)) return Optional.empty();
        enqueuePush.execute(notice);
        return Optional.of(notice);
    }
}
