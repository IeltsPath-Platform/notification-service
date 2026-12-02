package com.ieltspath.notification.application;

import com.ieltspath.events.learning.AiResultReportCreatedV1;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Tells the examiners about learners' reports of AI results. Reports are not assigned to anyone, so every active examiner
 * gets the same digest: the new reports since the last one, oldest first, and how many open reports are past their
 * deadline.
 *
 * <p>A run with new reports sends one digest per examiner for that hour. A run with only overdue reports sends at most one
 * reminder per examiner per day, so the reminders do not use up the examiner's daily mail allowance. The examiner list is
 * read from user-service before anything is marked: when it cannot be read the run is skipped and the reports wait for the
 * next one. A report decided before any digest named it is never mailed.
 */
@Slf4j
@Service
@ConditionalOnExpression("${notification.mail.enabled:false} and '${spring.mail.host:}' != '' and '${notification.mail.from:}' != '' and '${notification.mail.frontend-base-url:}' != '' and '${notification.mail.unsubscribe-secret:}' != ''")
public class AiReportDigestUseCase {
    static final int MAX_LINES = 10;
    /** At most this many new reports go into one run; the rest wait for the next. */
    static final int MAX_NEW_PER_RUN = 200;
    static final Duration KEEP_RESOLVED = Duration.ofDays(30);
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Set<String> SUBJECT_TYPES = Set.of("WRITING_SUBMISSION", "SPEAKING_SUBMISSION", "ASSESSMENT_ESSAY", "PLACEMENT_SPEAKING");
    private static final Set<String> REASONS = Set.of("OFFENSIVE", "WRONG_SCORE", "WRONG_FEEDBACK", "OTHER");

    private final AiReportAlertRepository alerts;
    private final ExaminerRoster roster;
    private final LearningMailUseCase mail;

    public AiReportDigestUseCase(AiReportAlertRepository alerts, ExaminerRoster roster, LearningMailUseCase mail) {
        this.alerts = alerts;
        this.roster = roster;
        this.mail = mail;
    }

    public void reportCreated(AiResultReportCreatedV1 event) {
        if (event == null || event.eventId() == null || event.reportId() == null || event.createdAt() == null
                || event.dueAt() == null || !event.dueAt().isAfter(event.createdAt())
                || !SUBJECT_TYPES.contains(event.subjectType()) || !REASONS.contains(event.reason())) {
            throw new IllegalArgumentException("AI result report created event is invalid");
        }
        alerts.recordCreated(event.reportId(), event.subjectType(), event.reason(), event.createdAt(), event.dueAt());
    }

    public void reportResolved(UUID reportId, Instant resolvedAt) {
        if (reportId == null || resolvedAt == null) throw new IllegalArgumentException("AI result report resolved event is invalid");
        alerts.recordResolved(reportId, resolvedAt);
    }

    /** Runs one digest; returns how many mails went out. */
    public int flush(Instant now) {
        alerts.deleteResolvedBefore(now.minus(KEEP_RESOLVED));
        List<AiReportAlertRepository.Alert> fresh = alerts.undigested(MAX_NEW_PER_RUN);
        long overdue = alerts.countOverdue(now);
        if (fresh.isEmpty() && overdue == 0) return 0;

        List<UUID> examiners;
        try {
            examiners = roster.activeExaminerIds();
        } catch (RuntimeException unavailable) {
            log.warn("AI report digest skipped, examiner list unavailable errorType={}", unavailable.getClass().getSimpleName());
            return 0;
        }
        if (examiners.isEmpty()) {
            log.warn("AI report digest skipped: no active examiner");
            return 0;
        }

        List<AiReportAlertRepository.Alert> named = List.of();
        if (!fresh.isEmpty()) {
            Set<UUID> marked = Set.copyOf(alerts.markDigested(fresh.stream().map(AiReportAlertRepository.Alert::reportId)
                    .toList(), now));
            // Another instance marked them first and sends this hour's digest itself.
            if (marked.isEmpty()) return 0;
            named = fresh.stream().filter(alert -> marked.contains(alert.reportId())).toList();
        }
        String period = named.isEmpty()
                ? "day:" + LocalDate.ofInstant(now, VIETNAM)
                : "hour:" + now.truncatedTo(ChronoUnit.HOURS);
        Map<String, Object> model = model(named, overdue, now);

        int sent = 0;
        for (UUID examinerId : examiners) {
            UUID digestId = UUID.nameUUIDFromBytes(("ai-report-digest:" + examinerId + ":" + period)
                    .getBytes(StandardCharsets.UTF_8));
            try {
                if (mail.sendAiReportDigest(digestId, examinerId, model)) sent++;
            } catch (RuntimeException failure) {
                log.warn("AI report digest not sent to one examiner errorType={}", failure.getClass().getSimpleName());
            }
        }
        return sent;
    }

    private static Map<String, Object> model(List<AiReportAlertRepository.Alert> named, long overdue, Instant now) {
        Map<String, Object> model = new HashMap<>();
        model.put("newCount", named.size());
        model.put("overdueCount", overdue);
        model.put("lines", named.stream().limit(MAX_LINES).map(alert -> line(alert, now)).toList());
        model.put("moreCount", Math.max(0, named.size() - MAX_LINES));
        return model;
    }

    /** One report as a line of the digest: what kind of result, why the learner reported it, and how long ago. */
    static String line(AiReportAlertRepository.Alert alert, Instant now) {
        return kind(alert.subjectType()) + " · " + reason(alert.reason()) + " · " + age(alert.createdAt(), now);
    }

    private static String kind(String subjectType) {
        return switch (subjectType == null ? "" : subjectType) {
            case "WRITING_SUBMISSION" -> "Writing";
            case "SPEAKING_SUBMISSION" -> "Speaking";
            case "ASSESSMENT_ESSAY" -> "Bài thi";
            case "PLACEMENT_SPEAKING" -> "Speaking đầu vào";
            default -> "Kết quả AI";
        };
    }

    private static String reason(String reason) {
        return switch (reason == null ? "" : reason) {
            case "OFFENSIVE" -> "Nội dung không phù hợp";
            case "WRONG_SCORE" -> "Điểm chưa đúng";
            case "WRONG_FEEDBACK" -> "Nhận xét chưa đúng";
            default -> "Khác";
        };
    }

    private static String age(Instant createdAt, Instant now) {
        if (createdAt == null) return "vừa gửi";
        long minutes = Math.max(0, Duration.between(createdAt, now).toMinutes());
        if (minutes < 60) return minutes <= 1 ? "vừa gửi" : minutes + " phút trước";
        long hours = minutes / 60;
        return hours < 24 ? hours + " giờ trước" : (hours / 24) + " ngày trước";
    }
}
