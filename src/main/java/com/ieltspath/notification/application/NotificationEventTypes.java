package com.ieltspath.notification.application;

import com.ieltspath.events.community.CommunityEventTypes;

import java.util.List;
import java.util.Set;

/** Event types that Notification stores and exposes as user preferences. */
public final class NotificationEventTypes {
    public static final String GRADING_REQUESTED = "assessment.grading-requested.v1";
    public static final String GRADING_DUE_SOON = "assessment.grading-due-soon.v1";
    public static final String GRADING_OVERDUE = "assessment.grading-overdue.v1";
    public static final String GRADING_COMPLETED = "assessment.grading-completed.v1";
    /** Stored for {@code assessment.grading-expiry.v1}; not a preference, so not in {@link #ORDERED}. */
    public static final String GRADING_CANCELLED = "assessment.grading-cancelled.v1";
    public static final String SUBSCRIPTION_GRANTED = "access.subscription-granted.v1";
    public static final String SUBSCRIPTION_EXPIRY_NOTICE = "access.subscription-expiry-notice.v1";
    public static final String RESULT_READY = "assessment.result-ready.v1";
    public static final String VOCABULARY_REVIEW_DUE = "library.vocabulary-review-due.v1";
    public static final String AI_RESULT_REPORT_RESOLVED = "learning.ai-result-report-resolved.v1";

    public static final List<String> ORDERED = List.of(
            CommunityEventTypes.POST_COMMENTED,
            CommunityEventTypes.COMMENT_REPLIED,
            CommunityEventTypes.COMMENT_MENTIONED,
            CommunityEventTypes.POST_REACTED,
            CommunityEventTypes.USER_FOLLOWED,
            GRADING_REQUESTED,
            GRADING_DUE_SOON,
            GRADING_OVERDUE,
            GRADING_COMPLETED,
            SUBSCRIPTION_GRANTED,
            SUBSCRIPTION_EXPIRY_NOTICE,
            RESULT_READY,
            VOCABULARY_REVIEW_DUE,
            AI_RESULT_REPORT_RESOLVED);
    public static final Set<String> ALL = Set.copyOf(ORDERED);

    private NotificationEventTypes() { }
}
