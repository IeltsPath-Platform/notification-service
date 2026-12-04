package com.ieltspath.notification.domain.vo;

import java.time.Instant;
import java.util.UUID;

/**
 * One stored notification addressed to a single recipient. It refers to a community post or comment, or to a grading job
 * ({@code gradingJobId}); the other references are null. A notification that carries its own text ({@code title},
 * {@code body}) and the result it opens ({@code data}) leaves those three null on every other type.
 */
public record Notification(UUID id, UUID actorId, UUID recipientId, String eventType, UUID postId, UUID commentId,
                           UUID gradingJobId, Instant createdAt, Instant readAt, String title, String body,
                           NotificationData data) {
    /** A notification without text of its own. */
    public Notification(UUID id, UUID actorId, UUID recipientId, String eventType, UUID postId, UUID commentId,
                        UUID gradingJobId, Instant createdAt, Instant readAt) {
        this(id, actorId, recipientId, eventType, postId, commentId, gradingJobId, createdAt, readAt, null, null, null);
    }
}
