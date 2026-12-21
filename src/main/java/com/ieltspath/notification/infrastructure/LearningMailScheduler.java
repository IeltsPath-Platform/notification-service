package com.ieltspath.notification.infrastructure;

import com.ieltspath.notification.application.LearningMailUseCase;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Sends the examiners' mails: new grading jobs about a minute after they arrive, learners' reports of AI results hourly. */
@Component
@ConditionalOnExpression(LearningMailGate.EXPRESSION)
public class LearningMailScheduler {
    private final LearningMailUseCase mail;
    private final com.ieltspath.notification.application.AiReportDigestUseCase aiReports;

    public LearningMailScheduler(LearningMailUseCase mail,
                                 com.ieltspath.notification.application.AiReportDigestUseCase aiReports) {
        this.mail = mail;
        this.aiReports = aiReports;
    }

    @Scheduled(fixedDelayString = "${notification.mail.examiner-digest-interval:PT1M}",
            initialDelayString = "${notification.mail.examiner-digest-initial-delay:PT1M}")
    public void flushExaminerDigests() {
        mail.flushExaminerDigests(Instant.now());
    }

    /**
     * Safe with several instances: new reports are claimed by one update, and every digest has a fixed id per examiner
     * and hour (or day), which the delivery log accepts once. The examiner list is read outside any transaction.
     */
    @Scheduled(fixedDelayString = "${notification.mail.ai-report-digest-interval:PT1H}",
            initialDelayString = "${notification.mail.ai-report-digest-initial-delay:PT6M}")
    public void flushAiReportDigests() {
        aiReports.flush(Instant.now());
    }
}
