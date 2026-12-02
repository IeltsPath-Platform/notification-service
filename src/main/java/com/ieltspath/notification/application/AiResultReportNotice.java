package com.ieltspath.notification.application;

import com.ieltspath.events.learning.AiResultReportResolvedV1;

import java.util.Set;

/**
 * What the learner is told when an examiner answers their report of an AI result: the contract check of the event, the
 * sentence for each outcome and the page the result opens. The inbox item and the email share these so they never disagree.
 * The examiner's note is learner-facing text written by staff; nothing here logs it.
 */
final class AiResultReportNotice {
    static final String TITLE = "Giáo viên đã phản hồi báo cáo kết quả AI";

    /** The learner's own list of reports, the page to open when the result itself has no address. */
    static final String REPORTS_PATH = "/submission-history?tab=ai-reports";

    private static final String ACCEPTED = "ACCEPTED";
    private static final String DISMISSED = "DISMISSED";
    private static final String SCORE = "SCORE";
    private static final String FEEDBACK = "FEEDBACK";
    private static final String ASSESSMENT_ESSAY = "ASSESSMENT_ESSAY";
    private static final String PLACEMENT_SPEAKING = "PLACEMENT_SPEAKING";
    private static final Set<String> SUBJECT_TYPES = Set.of("WRITING_SUBMISSION", "SPEAKING_SUBMISSION", ASSESSMENT_ESSAY, PLACEMENT_SPEAKING);

    private AiResultReportNotice() { }

    /** @throws IllegalArgumentException when the event does not follow {@code ai-result-report-v1} */
    static void require(AiResultReportResolvedV1 event) {
        if (event == null || event.eventId() == null || event.reportId() == null || event.userId() == null
                || event.subjectId() == null || event.resolvedAt() == null || !SUBJECT_TYPES.contains(event.subjectType())
                || event.refundedPoints() < 0 || !consistentOutcome(event.status(), event.fault())) {
            throw new IllegalArgumentException("Unsupported AI result report resolved event");
        }
    }

    /** An accepted report names the fault the examiner found; a dismissed one has none. */
    private static boolean consistentOutcome(String status, String fault) {
        if (ACCEPTED.equals(status)) return SCORE.equals(fault) || FEEDBACK.equals(fault);
        return DISMISSED.equals(status) && fault == null;
    }

    /** The outcome in one sentence; the refund part appears only when points were given back. */
    static String body(AiResultReportResolvedV1 event) {
        if (DISMISSED.equals(event.status())) return "Kết quả AI được giữ nguyên.";
        String refund = event.refundedPoints() > 0 ? ", đã hoàn " + event.refundedPoints() + " point" : "";
        String finding = SCORE.equals(event.fault()) ? "AI chấm sai điểm" : "Nhận xét của AI chưa phù hợp";
        return finding + refund + ".";
    }

    /**
     * Where the web opens the reported result: a Writing or Speaking submission by its id, a test essay by its attempt,
     * otherwise the learner's list of reports.
     */
    static String resultPath(AiResultReportResolvedV1 event) {
        return switch (event.subjectType()) {
            case "WRITING_SUBMISSION" -> "/practice/writing/submissions/" + event.subjectId() + "/result";
            case "SPEAKING_SUBMISSION" -> "/practice/speaking/submissions/" + event.subjectId() + "/result";
            case ASSESSMENT_ESSAY -> event.attemptId() == null ? REPORTS_PATH : "/learn/results/" + event.attemptId();
            case PLACEMENT_SPEAKING -> "/placement/results/" + event.subjectId();
            default -> REPORTS_PATH;
        };
    }
}
