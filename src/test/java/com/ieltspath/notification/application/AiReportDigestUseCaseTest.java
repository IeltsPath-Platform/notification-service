package com.ieltspath.notification.application;

import com.ieltspath.events.learning.AiResultReportCreatedV1;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiReportDigestUseCaseTest {
    private static final Instant NOW = Instant.parse("2026-12-10T03:05:00Z");

    private final AiReportAlertRepository alerts = mock(AiReportAlertRepository.class);
    private final ExaminerRoster roster = mock(ExaminerRoster.class);
    private final LearningMailUseCase mail = mock(LearningMailUseCase.class);
    private final AiReportDigestUseCase digest = new AiReportDigestUseCase(alerts, roster, mail);
    private final UUID lan = UUID.randomUUID();
    private final UUID minh = UUID.randomUUID();

    private static AiReportAlertRepository.Alert alert(int minutesAgo) {
        return new AiReportAlertRepository.Alert(UUID.randomUUID(), "WRITING_SUBMISSION", "WRONG_SCORE",
                NOW.minus(Duration.ofMinutes(minutesAgo)), NOW.plus(Duration.ofHours(70)));
    }

    @Test
    void nothingNewAndNothingOverdueAsksNobodyAndSendsNothing() {
        when(alerts.undigested(anyInt())).thenReturn(List.of());

        assertEquals(0, digest.flush(NOW));

        verifyNoInteractions(roster, mail);
        verify(alerts).deleteResolvedBefore(NOW.minus(Duration.ofDays(30)));
    }

    @Test
    void anotherInstanceThatMarkedTheNewReportsFirstSendsThemSoThisOneSendsNothing() {
        var fresh = alert(5);
        when(alerts.undigested(anyInt())).thenReturn(List.of(fresh));
        when(roster.activeExaminerIds()).thenReturn(List.of(lan));
        when(alerts.markDigested(anyCollection(), eq(NOW))).thenReturn(List.of());

        assertEquals(0, digest.flush(NOW));

        verify(mail, never()).sendAiReportDigest(any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void atMostTenLinesAreListedAndTheRestIsCounted() {
        List<AiReportAlertRepository.Alert> fresh = IntStream.range(0, 13).mapToObj(i -> alert(60 - i)).toList();
        when(alerts.undigested(anyInt())).thenReturn(fresh);
        when(roster.activeExaminerIds()).thenReturn(List.of(lan));
        when(alerts.markDigested(anyCollection(), eq(NOW)))
                .thenReturn(fresh.stream().map(AiReportAlertRepository.Alert::reportId).toList());
        when(mail.sendAiReportDigest(any(), any(), any())).thenReturn(true);

        assertEquals(1, digest.flush(NOW));

        ArgumentCaptor<Map<String, Object>> model = ArgumentCaptor.forClass(Map.class);
        verify(mail).sendAiReportDigest(any(), eq(lan), model.capture());
        assertEquals(13, model.getValue().get("newCount"));
        assertEquals(10, ((List<String>) model.getValue().get("lines")).size());
        assertEquals(3, model.getValue().get("moreCount"));
        assertEquals(0L, model.getValue().get("overdueCount"));
        assertEquals("Writing · Điểm chưa đúng · 1 giờ trước", ((List<String>) model.getValue().get("lines")).getFirst());
    }

    @Test
    void aMailThatFailsForOneExaminerDoesNotStopTheOthersAndEachDigestHasItsOwnId() {
        var fresh = alert(5);
        when(alerts.undigested(anyInt())).thenReturn(List.of(fresh));
        when(roster.activeExaminerIds()).thenReturn(List.of(lan, minh));
        when(alerts.markDigested(anyCollection(), eq(NOW))).thenReturn(List.of(fresh.reportId()));
        when(mail.sendAiReportDigest(any(), eq(lan), any())).thenThrow(new IllegalStateException("smtp down"));
        when(mail.sendAiReportDigest(any(), eq(minh), any())).thenReturn(true);

        assertEquals(1, digest.flush(NOW));

        ArgumentCaptor<UUID> ids = ArgumentCaptor.forClass(UUID.class);
        verify(mail, times(2)).sendAiReportDigest(ids.capture(), any(), any());
        assertEquals(2, ids.getAllValues().stream().distinct().count());
    }

    @Test
    void noActiveExaminerMarksNothing() {
        when(alerts.undigested(anyInt())).thenReturn(List.of(alert(5)));
        when(roster.activeExaminerIds()).thenReturn(List.of());

        assertEquals(0, digest.flush(NOW));

        verify(alerts, never()).markDigested(anyCollection(), any());
    }

    @Test
    void theAgeOfAReportReadsInMinutesHoursOrDays() {
        assertEquals("Speaking · Nhận xét chưa đúng · vừa gửi", AiReportDigestUseCase.line(
                new AiReportAlertRepository.Alert(UUID.randomUUID(), "SPEAKING_SUBMISSION", "WRONG_FEEDBACK", NOW, NOW), NOW));
        assertEquals("Bài thi · Nội dung không phù hợp · 2 ngày trước", AiReportDigestUseCase.line(
                new AiReportAlertRepository.Alert(UUID.randomUUID(), "ASSESSMENT_ESSAY", "OFFENSIVE",
                        NOW.minus(Duration.ofHours(50)), NOW), NOW));
        assertEquals("Speaking đầu vào · Điểm chưa đúng · vừa gửi", AiReportDigestUseCase.line(
                new AiReportAlertRepository.Alert(UUID.randomUUID(), "PLACEMENT_SPEAKING", "WRONG_SCORE", NOW, NOW), NOW));
        assertEquals("Writing · Khác · 45 phút trước", AiReportDigestUseCase.line(
                new AiReportAlertRepository.Alert(UUID.randomUUID(), "WRITING_SUBMISSION", "OTHER",
                        NOW.minus(Duration.ofMinutes(45)), NOW), NOW));
    }

    @Test
    void anEventWithoutItsFieldsOrWithUnknownValuesBreaksTheContract() {
        UUID id = UUID.randomUUID();
        for (var broken : List.of(
                new AiResultReportCreatedV1(null, id, id, "WRITING_SUBMISSION", "WRONG_SCORE", NOW, NOW.plusSeconds(60)),
                new AiResultReportCreatedV1(id, null, id, "WRITING_SUBMISSION", "WRONG_SCORE", NOW, NOW.plusSeconds(60)),
                new AiResultReportCreatedV1(id, id, id, "ESSAY", "WRONG_SCORE", NOW, NOW.plusSeconds(60)),
                new AiResultReportCreatedV1(id, id, id, "WRITING_SUBMISSION", "BORING", NOW, NOW.plusSeconds(60)),
                new AiResultReportCreatedV1(id, id, id, "WRITING_SUBMISSION", "WRONG_SCORE", NOW, NOW),
                new AiResultReportCreatedV1(id, id, id, "WRITING_SUBMISSION", "WRONG_SCORE", null, NOW))) {
            assertThrows(IllegalArgumentException.class, () -> digest.reportCreated(broken));
        }
        assertThrows(IllegalArgumentException.class, () -> digest.reportResolved(null, NOW));
        verify(alerts, never()).recordCreated(any(), any(), any(), any(), any());
    }
}
