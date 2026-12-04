package com.ieltspath.notification.application;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The learners' reports of AI results that the examiners' digest is about. */
public interface AiReportAlertRepository {
    /** Keeps a new report; a repeat changes nothing, and a decision that arrived first is kept. */
    void recordCreated(UUID reportId, String subjectType, String reason, Instant createdAt, Instant dueAt);

    /** Closes the report: it is no longer new nor overdue. Works whether or not the report itself has arrived. */
    void recordResolved(UUID reportId, Instant resolvedAt);

    /** Open reports no digest has named yet, oldest first, at most {@code limit}. */
    List<Alert> undigested(int limit);

    /** How many open reports are past their deadline. */
    long countOverdue(Instant now);

    /**
     * Marks these reports as named by a digest and returns those this call marked; a report another instance marked
     * first is left out, so two instances never send the same new report.
     */
    List<UUID> markDigested(Collection<UUID> reportIds, Instant at);

    /** Forgets reports decided before {@code before}; they no longer matter to any digest. */
    int deleteResolvedBefore(Instant before);

    record Alert(UUID reportId, String subjectType, String reason, Instant createdAt, Instant dueAt) { }
}
