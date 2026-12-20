package com.ieltspath.notification.application;

import com.ieltspath.events.assessment.AssessmentCompletedV2;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The words of a result notice, the same in the inbox, the push and the mail: which kind of test, its title when the
 * event carries one, and the overall band when the result has one.
 */
public record ResultReadyCopy(String title, String body) {
    private static final int MAX_TEST_NAME = 120;

    public static ResultReadyCopy of(AssessmentCompletedV2.Data data) {
        boolean placement = ResultReadyRule.PLACEMENT.equals(data.assessmentType());
        String kind = placement ? "bài test đầu vào" : "bài thi thử";
        String name = testName(data.packageTitle());
        String test = name == null ? kind : kind + " \u201C" + name + "\u201D";
        String band = band(data.overallBand());
        String title = placement ? "Đã có kết quả bài test đầu vào" : "Đã có kết quả bài thi thử";
        String body;
        if (placement) {
            body = "Kết quả " + test + " đã đủ 4 kỹ năng" + (band == null ? "." : ": band " + band + ".");
        } else {
            body = "Kết quả " + test + " đã có" + (band == null ? "." : ": band " + band + ".");
        }
        return new ResultReadyCopy(title, body);
    }

    /** For a placement result whose Writing or Speaking an examiner still has to grade. */
    static ResultReadyCopy awaitingExaminer(AssessmentCompletedV2.Data data) {
        String name = testName(data.packageTitle());
        String test = name == null ? "bài test đầu vào" : "bài test đầu vào \u201C" + name + "\u201D";
        return new ResultReadyCopy("Bài test đầu vào đang chờ giáo viên chấm", "AI chưa chấm được một phần " + test
                + " nên phần đó đã được chuyển cho giáo viên. Bạn sẽ được báo khi có đủ kết quả.");
    }

    private static String testName(String title) {
        if (title == null || title.isBlank()) return null;
        String name = title.strip().replaceAll("\\s+", " ");
        return name.length() <= MAX_TEST_NAME ? name : name.substring(0, MAX_TEST_NAME - 1).stripTrailing() + "\u2026";
    }

    /** An IELTS band is a whole or half number; one decimal place shows it as a learner reads it (6.0, 6.5). */
    private static String band(BigDecimal overallBand) {
        return overallBand == null ? null : overallBand.setScale(1, RoundingMode.HALF_UP).toPlainString();
    }
}
