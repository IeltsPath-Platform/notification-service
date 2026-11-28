package com.ieltspath.notification.application;

import java.util.UUID;

/** Remembers which session revocation events were applied, so a redelivered event is applied once. */
public interface ProcessedSessionRevocationStore {
    /** Records the event in the caller's transaction; false when it was already recorded. */
    boolean markProcessed(UUID eventId, UUID userId);
}
