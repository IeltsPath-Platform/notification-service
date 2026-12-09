package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.ieltspath.events.assessment.GradingPoolWaitingV1;
import com.ieltspath.events.messaging.MessageRetry;
import com.ieltspath.notification.application.ExaminerRoster;
import com.ieltspath.notification.application.GradingPoolWaitingUseCase;
import com.ieltspath.notification.application.LearningMailUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.support.StaticApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GradingPoolWaitingListenerTest {
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void disabledMailStillRegistersListenerAndAcknowledgesWithoutRosterOrSend() throws Exception {
        var digest = mock(GradingPoolWaitingUseCase.class);
        var retry = mock(MessageRetry.class);
        var message = message(2, "hour:2026-12-09T09:00:00Z");
        new ApplicationContextRunner().withUserConfiguration(GradingPoolWaitingListener.class)
                .withBean(ObjectMapper.class, () -> json)
                .withBean(GradingPoolWaitingUseCase.class, () -> digest)
                .withBean("gradingPoolWaitingRetry", MessageRetry.class, () -> retry)
                .withPropertyValues("notification.mail.enabled=false")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    clearInvocations(retry);
                    context.getBean(GradingPoolWaitingListener.class).onGradingPoolWaiting(message);
                    verifyNoInteractions(digest, retry);
                });
    }

    @Test
    void disabledTemplateDoesNotReadRoster() {
        var roster = mock(ExaminerRoster.class);
        var mail = mock(LearningMailUseCase.class);
        new GradingPoolWaitingUseCase(roster, false).execute(null, mail);
        verifyNoInteractions(roster, mail);
    }

    @Test
    void invalidCountsAndPeriodAreRejectedEvenWhenMailIsOff() throws Exception {
        try (var context = new StaticApplicationContext()) {
            var listener = new GradingPoolWaitingListener(json, context.getBeanProvider(LearningMailUseCase.class),
                    mock(GradingPoolWaitingUseCase.class), mock(MessageRetry.class));
            assertThrows(AmqpRejectAndDontRequeueException.class,
                    () -> listener.onGradingPoolWaiting(message(6, "hour:2026-12-09T09:00:00Z")));
            assertThrows(AmqpRejectAndDontRequeueException.class,
                    () -> listener.onGradingPoolWaiting(message(2, "day:2026-12-09")));
        }
    }

    private Message message(long fresh, String period) throws Exception {
        var event = new GradingPoolWaitingV1(UUID.randomUUID(), GradingPoolWaitingV1.EVENT_TYPE,
                Instant.parse("2026-12-09T09:00:00Z"), period, 5, fresh, 1);
        return MessageBuilder.withBody(json.writeValueAsBytes(event)).setMessageId(event.eventId().toString())
                .setReceivedRoutingKey(GradingPoolWaitingV1.EVENT_TYPE).build();
    }
}
