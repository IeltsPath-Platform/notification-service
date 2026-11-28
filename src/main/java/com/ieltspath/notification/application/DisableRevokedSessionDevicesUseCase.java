package com.ieltspath.notification.application;

import com.ieltspath.events.user.UserSessionsRevokedV1;
import com.ieltspath.notification.domain.repository.NotificationDeviceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * Stops pushes to devices whose sign-in session ended. A device remembers the session it registered with; one
 * registered before sessions were recorded has none and is switched off only when every session of its user ends.
 */
@Service
public class DisableRevokedSessionDevicesUseCase {
    private final NotificationDeviceRepository devices;
    private final ProcessedSessionRevocationStore processed;

    public DisableRevokedSessionDevicesUseCase(NotificationDeviceRepository devices,
                                               ProcessedSessionRevocationStore processed) {
        this.devices = devices;
        this.processed = processed;
    }

    /**
     * Returns how many devices were disabled; 0 for an event already applied.
     *
     * @throws IllegalArgumentException when the event breaks the {@code user.sessions-revoked.v1} contract
     */
    @Transactional
    public int execute(UserSessionsRevokedV1 event) {
        requireValid(event);
        if (!processed.markProcessed(event.eventId(), event.userId())) return 0;
        if (!event.allSessions()) return devices.disableSessions(event.userId(), event.sessionIds());
        return devices.disableAllSessions(event.userId(), event.occurredAt(), event.exceptSessionId());
    }

    private static void requireValid(UserSessionsRevokedV1 event) {
        if (event == null || event.eventId() == null || !UserSessionsRevokedV1.EVENT_TYPE.equals(event.eventType())
                || event.occurredAt() == null || event.userId() == null) {
            throw new IllegalArgumentException("invalid user.sessions-revoked.v1 event");
        }
        List<java.util.UUID> sessions = event.sessionIds();
        if (event.allSessions()) {
            if (sessions != null && !sessions.isEmpty()) {
                throw new IllegalArgumentException("an all-sessions event lists no session");
            }
        } else if (sessions == null || sessions.isEmpty() || sessions.stream().anyMatch(Objects::isNull)
                || event.exceptSessionId() != null) {
            throw new IllegalArgumentException("a sessions event lists at least one session and keeps none");
        }
    }
}
