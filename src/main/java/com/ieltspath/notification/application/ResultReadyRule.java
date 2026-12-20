package com.ieltspath.notification.application;

import com.ieltspath.events.assessment.AssessmentCompletedV2;

/**
 * When the learner hears that a test result is ready, in the inbox and by mail. A mock exam is announced at its first
 * graded version. A placement test is announced once its result has every skill: a version still waiting for an examiner
 * ({@code partial}) is skipped and the version that completes it is announced instead. The first such version gets an inbox
 * notice of its own, without a mail, so a learner who left the page knows an examiner has part of the test.
 */
public final class ResultReadyRule {
    static final String PLACEMENT = "PLACEMENT";
    static final String MOCK = "MOCK";

    private ResultReadyRule() { }

    public static boolean announces(AssessmentCompletedV2.Data data) {
        if (data == null || !"COMPLETED".equals(data.status())) return false;
        if (PLACEMENT.equals(data.assessmentType())) return !Boolean.TRUE.equals(data.partial());
        return MOCK.equals(data.assessmentType()) && data.resultVersion() == 1;
    }

    /** The first version of a placement result that an examiner must complete; a later one that still waits says nothing new. */
    static boolean announcesExaminer(AssessmentCompletedV2.Data data) {
        return data != null && "COMPLETED".equals(data.status()) && PLACEMENT.equals(data.assessmentType())
                && Boolean.TRUE.equals(data.partial()) && data.resultVersion() == 1;
    }

    /** The page that shows the result: the report of that placement test or mock exam. */
    public static String resultPath(AssessmentCompletedV2.Data data) {
        return PLACEMENT.equals(data.assessmentType())
                ? "/learn/placement/results/" + data.attemptId() : "/mock-exams/attempts/" + data.attemptId() + "/result";
    }
}
