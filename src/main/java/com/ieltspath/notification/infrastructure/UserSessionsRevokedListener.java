package com.ieltspath.notification.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.events.messaging.DeadLetterParking;
import com.ieltspath.events.user.UserSessionsRevokedV1;
import com.ieltspath.notification.application.DisableRevokedSessionDevicesUseCase;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Switches off push devices of ended sign-in sessions. The message is acknowledged only after the devices are disabled
 * and the event id is recorded in one committed transaction; a temporary failure goes to the retry queue, a broken
 * contract or the last failed attempt to the dead-letter queue.
 */
@Component
public class UserSessionsRevokedListener {
    private static final Logger log = LoggerFactory.getLogger(UserSessionsRevokedListener.class);
    private static final String FAILURE_HEADER = "x-notification-failure";
    private static final DeadLetterParking PARKING = new DeadLetterParking(
            SessionRevocationMessagingConfig.QUEUE, SessionRevocationMessagingConfig.DEAD_LETTER_EXCHANGE,
            SessionRevocationMessagingConfig.DEAD_LETTER_QUEUE, FAILURE_HEADER);

    private final ObjectMapper json;
    private final DisableRevokedSessionDevicesUseCase disableDevices;
    private final int maxAttempts;

    public UserSessionsRevokedListener(ObjectMapper json, DisableRevokedSessionDevicesUseCase disableDevices,
                                       @Value("${notification.messaging.max-delivery-attempts:5}") int maxAttempts) {
        this.json = json;
        this.disableDevices = disableDevices;
        this.maxAttempts = maxAttempts;
    }

    @RabbitListener(queues = SessionRevocationMessagingConfig.QUEUE, ackMode = "MANUAL",
            autoStartup = "${notification.messaging.consumer-enabled:true}")
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        UserSessionsRevokedV1 event;
        try {
            event = json.readValue(message.getBody(), UserSessionsRevokedV1.class);
        } catch (Exception unreadable) {
            PARKING.park(message, channel, "contract violation");
            return;
        }
        try {
            int disabled = disableDevices.execute(event);
            channel.basicAck(tag, false);
            log.info("Session revocation applied: eventId={}, disabledDevices={}", event.eventId(), disabled);
        } catch (IllegalArgumentException invalid) {
            PARKING.park(message, channel, "contract violation");
        } catch (RuntimeException failure) {
            int attempt = PARKING.previousFailures(message) + 1;
            log.warn("Session revocation event failed: eventId={}, attempt={}, errorType={}",
                    event.eventId(), attempt, failure.getClass().getSimpleName());
            if (attempt >= maxAttempts) {
                PARKING.park(message, channel, "exhausted after " + attempt + " attempts: " + failure.getClass().getSimpleName());
            } else {
                channel.basicNack(tag, false, false);
            }
        }
    }

}
