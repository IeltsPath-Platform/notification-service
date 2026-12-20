package com.ieltspath.notification.application;

import com.ieltspath.events.community.CommunityEventTypes;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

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
    /**
     * Part of a placement test went to an examiner because the AI could not grade it. Not a preference, so not in
     * {@link #ORDERED}: the {@link #RESULT_READY} switch decides for both notices of a result.
     */
    public static final String RESULT_AWAITING_EXAMINER = "assessment.result-awaiting-examiner.v1";
    public static final String VOCABULARY_REVIEW_DUE = "library.vocabulary-review-due.v1";
    public static final String AI_RESULT_REPORT_RESOLVED = "learning.ai-result-report-resolved.v1";

    /** The switches shown to the user, in display order. */
    public static final List<String> ORDERED = List.of(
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

    /**
     * Community no longer has comments, so these switches are not shown. They stay accepted: comment events already
     * queued still consult the stored choice, and an older app may still send an update for them.
     */
    public static final List<String> RETIRED = List.of(
            CommunityEventTypes.POST_COMMENTED,
            CommunityEventTypes.COMMENT_REPLIED,
            CommunityEventTypes.COMMENT_MENTIONED);

    public static final Set<String> ALL = Set.copyOf(Stream.concat(ORDERED.stream(), RETIRED.stream()).toList());

    private NotificationEventTypes() { }
}
