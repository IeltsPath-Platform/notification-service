package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.learning.AiResultReportResolvedV1;
import com.ieltspath.events.messaging.MessageRetry;
import com.ieltspath.notification.application.RecordAiResultReportResolvedUseCase;
import com.ieltspath.notification.domain.vo.Notification;
import com.ieltspath.notification.domain.vo.NotificationData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stores the examiner's answer to a learner's AI result report as an inbox item and pushes it. A payload that cannot be
 * read or breaks its contract is refused and dead-lettered; any other failure goes to the retry route. The event carries
 * the examiner's note, so a failure is logged by type only.
 */
@Component
public class AiResultReportResolvedListener {
    private static final Logger log = LoggerFactory.getLogger(AiResultReportResolvedListener.class);
    private final ObjectMapper mapper;
    private final RecordAiResultReportResolvedUseCase record;
    private final NoticePushBridge noticePush;
    private final MessageRetry retry;

    public AiResultReportResolvedListener(ObjectMapper mapper, RecordAiResultReportResolvedUseCase record,
                                          NoticePushBridge noticePush,
                                          @Qualifier(AiResultReportResolvedMessagingConfig.RETRY) MessageRetry retry) {
        this.mapper = mapper;
        this.record = record;
        this.noticePush = noticePush;
        this.retry = retry;
    }

    @RabbitListener(queues = AiResultReportResolvedTopology.QUEUE,
            containerFactory = AiResultReportResolvedMessagingConfig.CONTAINER_FACTORY)
    public void onAiResultReportResolved(Message message) {
        AiResultReportResolvedV1 event;
        try {
            event = mapper.readValue(message.getBody(), AiResultReportResolvedV1.class);
        } catch (IOException | RuntimeException malformed) {
            throw new AmqpRejectAndDontRequeueException("Unreadable AI result report resolved event", malformed);
        }
        try {
            record.execute(event, message.getMessageProperties().getReceivedRoutingKey(),
                    message.getMessageProperties().getMessageId()).ifPresent(this::push);
        } catch (IllegalArgumentException invalid) {
            throw new AmqpRejectAndDontRequeueException("AI result report resolved event breaks its contract", invalid);
        } catch (RuntimeException temporary) {
            log.warn("AI result report inbox notice will be retried: errorType={}", temporary.getClass().getSimpleName());
            retry.retryLater(message, temporary);
        }
    }

    private void push(Notification notice) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", notice.id());
        payload.put("actorId", notice.actorId());
        payload.put("eventType", notice.eventType());
        payload.put("createdAt", notice.createdAt().toString());
        payload.put("title", notice.title());
        payload.put("body", notice.body());
        NotificationData data = notice.data();
        if (data != null) {
            Map<String, Object> reported = new LinkedHashMap<>();
            reported.put("reportId", data.reportId().toString());
            reported.put("subjectType", data.subjectType());
            reported.put("subjectId", data.subjectId().toString());
            reported.put("attemptId", data.attemptId() == null ? null : data.attemptId().toString());
            payload.put("data", reported);
        }
        noticePush.pushToUser(notice.recipientId(), payload);
    }
}
