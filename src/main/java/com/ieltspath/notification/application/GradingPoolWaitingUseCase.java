package com.ieltspath.notification.application;

import com.ieltspath.events.assessment.GradingPoolWaitingV1;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

@Service
public class GradingPoolWaitingUseCase {
    private static final Logger log = LoggerFactory.getLogger(GradingPoolWaitingUseCase.class);
    private final ExaminerRoster roster;
    private final boolean enabled;

    public GradingPoolWaitingUseCase(ExaminerRoster roster,
            @Value("${notification.mail.templates.examiner-pool-waiting.enabled:true}") boolean enabled) {
        this.roster = roster;
        this.enabled = enabled;
    }

    public void execute(GradingPoolWaitingV1 event, LearningMailUseCase mail) {
        if (!enabled) return;
        var examiners = roster.activeExaminerIds();
        if (examiners.isEmpty()) {
            log.info("Grading pool digest skipped: no active examiner");
            return;
        }
        var model = Map.<String, Object>of("waitingCount", event.waitingCount(), "newCount", event.newCount(),
                "overdueCount", event.overdueCount());
        for (UUID examiner : examiners) {
            UUID digestId = UUID.nameUUIDFromBytes(("grading-pool:" + examiner + ":" + event.periodKey())
                    .getBytes(StandardCharsets.UTF_8));
            mail.sendGradingPoolDigest(digestId, examiner, model);
        }
    }
}
