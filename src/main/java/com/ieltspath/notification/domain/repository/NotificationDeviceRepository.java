package com.ieltspath.notification.domain.repository;

import com.ieltspath.notification.domain.vo.NotificationDevice;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface NotificationDeviceRepository {
    /** {@code sessionId} is the sign-in session of the registering request, or null when its token carries none. */
    void register(UUID userId, UUID installationId, UUID sessionId, String provider, String platform, String token,
                  String appVersion);
    void disable(UUID userId, UUID installationId);
    List<NotificationDevice> findActiveByUser(UUID userId);

    /** Disables the user's active devices registered with one of {@code sessionIds}; returns how many. */
    int disableSessions(UUID userId, Collection<UUID> sessionIds);

    /**
     * Disables the user's active devices last registered at or before {@code revokedAt}; a device registered later
     * belongs to a session started after the revocation. With {@code keptSessionId} set, devices of that session and
     * devices whose session is unknown (registered before sessions were recorded) are kept, since either may be the
     * device the request came from. Returns how many were disabled.
     */
    int disableAllSessions(UUID userId, Instant revokedAt, UUID keptSessionId);
}
