package com.ieltspath.notification.application;

import com.ieltspath.events.user.UserSessionsRevokedV1;
import com.ieltspath.notification.domain.repository.NotificationDeviceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DisableRevokedSessionDevicesUseCaseTest {
    @Mock NotificationDeviceRepository devices;
    @Mock ProcessedSessionRevocationStore processed;

    private final UUID userId = UUID.randomUUID();
    private final Instant at = Instant.parse("2026-11-29T01:00:00Z");

    private DisableRevokedSessionDevicesUseCase useCase() {
        return new DisableRevokedSessionDevicesUseCase(devices, processed);
    }

    private UserSessionsRevokedV1 event(boolean all, List<UUID> sessions, UUID kept) {
        return new UserSessionsRevokedV1(UUID.randomUUID(), UserSessionsRevokedV1.EVENT_TYPE, at, userId, all, sessions,
                kept, "LOGOUT");
    }

    @Test
    void namedSessionsDisableTheirDevices() {
        UUID session = UUID.randomUUID();
        var event = event(false, List.of(session), null);
        when(processed.markProcessed(event.eventId(), userId)).thenReturn(true);
        when(devices.disableSessions(userId, List.of(session))).thenReturn(1);

        assertThat(useCase().execute(event)).isEqualTo(1);
    }

    @Test
    void everySessionDisablesDevicesRegisteredBeforeTheRevocation() {
        var event = event(true, List.of(), null);
        when(processed.markProcessed(event.eventId(), userId)).thenReturn(true);

        useCase().execute(event);

        verify(devices).disableAllSessions(userId, at, null);
    }

    @Test
    void everyOtherSessionKeepsTheCurrentOne() {
        UUID kept = UUID.randomUUID();
        var event = event(true, null, kept);
        when(processed.markProcessed(event.eventId(), userId)).thenReturn(true);

        useCase().execute(event);

        verify(devices).disableAllSessions(userId, at, kept);
    }

    @Test
    void anEventAlreadyAppliedChangesNothing() {
        var event = event(false, List.of(UUID.randomUUID()), null);
        when(processed.markProcessed(event.eventId(), userId)).thenReturn(false);

        assertThat(useCase().execute(event)).isZero();
        verifyNoInteractions(devices);
    }

    @Test
    void eventsThatBreakTheContractAreRejectedBeforeAnyWrite() {
        UUID session = UUID.randomUUID();
        List<UserSessionsRevokedV1> broken = List.of(
                event(false, List.of(), null),
                event(false, null, null),
                event(false, Arrays.asList(session, null), null),
                event(false, List.of(session), UUID.randomUUID()),
                event(true, List.of(session), null),
                new UserSessionsRevokedV1(null, UserSessionsRevokedV1.EVENT_TYPE, at, userId, true, List.of(), null, null),
                new UserSessionsRevokedV1(UUID.randomUUID(), "user.deleted.v1", at, userId, true, List.of(), null, null),
                new UserSessionsRevokedV1(UUID.randomUUID(), UserSessionsRevokedV1.EVENT_TYPE, null, userId, true,
                        List.of(), null, null),
                new UserSessionsRevokedV1(UUID.randomUUID(), UserSessionsRevokedV1.EVENT_TYPE, at, null, true,
                        List.of(), null, null));

        for (UserSessionsRevokedV1 event : broken) {
            assertThatThrownBy(() -> useCase().execute(event)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(devices, processed);
    }
}
