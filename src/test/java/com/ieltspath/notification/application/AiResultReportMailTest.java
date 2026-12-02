package com.ieltspath.notification.application;

import com.ieltspath.events.learning.AiResultReportResolvedV1;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What the learner's mail about an examiner's answer carries, and when it is not sent. */
class AiResultReportMailTest {
    private static final RenderedMail RENDERED = new RenderedMail("subject", "<p>html</p>", "text");
    private static final String BASE = "https://learn.example.test";

    private MailTemplateRenderer renderer;
    private MailSender sender;
    private MailDeliveryRepository deliveries;
    private LearningMailRepository repository;
    private LearningMailUseCase useCase;
    private final UUID learner = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        renderer = mock(MailTemplateRenderer.class);
        sender = mock(MailSender.class);
        deliveries = mock(MailDeliveryRepository.class);
        repository = mock(LearningMailRepository.class);
        when(renderer.render(any(), anyMap())).thenReturn(RENDERED);
        when(repository.learningEnabled(any())).thenReturn(true);
        when(repository.findContact(learner))
                .thenReturn(Optional.of(new LearningMailRepository.Contact("learner@example.test", "An")));
        when(deliveries.reserveDailyNonSecuritySlot(any(), any(), any(), any(), any())).thenReturn(true);
        useCase = new LearningMailUseCase(renderer, sender, deliveries, repository, new MailUnsubscribeTokens("test-secret-with-enough-length"));
        ReflectionTestUtils.setField(useCase, "frontendBaseUrl", BASE + "/");
        ReflectionTestUtils.setField(useCase, "apiBaseUrl", "https://api.example.test");
    }

    private AiResultReportResolvedV1 event(String subjectType, UUID subjectId, UUID attemptId, String status, String fault,
                                           int refunded, String note) {
        return new AiResultReportResolvedV1(UUID.randomUUID(), UUID.randomUUID(), learner, subjectType, subjectId,
                attemptId, status, fault, refunded, note, Instant.parse("2026-12-02T09:30:00Z"));
    }

    private Map<String, Object> sentModel(AiResultReportResolvedV1 event) {
        useCase.aiResultReportResolved(event);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> model = ArgumentCaptor.forClass(Map.class);
        verify(renderer).render(eq(MailTemplate.AI_RESULT_REPORT_RESOLVED), model.capture());
        verify(sender).send("learner@example.test", RENDERED);
        verify(deliveries).recordSent(eq(event.eventId()), eq("ai-result-report-resolved"), any());
        return model.getValue();
    }

    @Test
    void theMailCarriesTheOutcomeTheNoteAndALinkToTheTestResult() {
        UUID attempt = UUID.randomUUID();
        var event = event("ASSESSMENT_ESSAY", UUID.randomUUID(), attempt, "ACCEPTED", "SCORE", 0, "  Cô đã chấm lại bài.  ");

        Map<String, Object> model = sentModel(event);

        assertEquals("AI chấm sai điểm.", model.get("outcome"));
        assertEquals("Cô đã chấm lại bài.", model.get("note"));
        assertEquals(BASE + "/learn/results/" + attempt, model.get("actionLink"));
        assertEquals("An", model.get("displayName"));
        assertTrue(String.valueOf(model.get("unsubscribeLink")).startsWith("https://api.example.test/mail/unsubscribe?token="));
    }

    @Test
    void theOutcomeSentenceNamesTheRefundWhenPointsCameBack() {
        var event = event("WRITING_SUBMISSION", UUID.randomUUID(), null, "ACCEPTED", "FEEDBACK", 4, "Nhận xét đã được sửa.");

        assertEquals("Nhận xét của AI chưa phù hợp, đã hoàn 4 point.", sentModel(event).get("outcome"));
    }

    @Test
    void aDismissedReportKeepsTheResultAndStillShowsTheNote() {
        var event = event("SPEAKING_SUBMISSION", UUID.randomUUID(), null, "DISMISSED", null, 0, "Điểm phù hợp với bài nói.");

        Map<String, Object> model = sentModel(event);

        assertEquals("Kết quả AI được giữ nguyên.", model.get("outcome"));
        assertEquals("Điểm phù hợp với bài nói.", model.get("note"));
    }

    @Test
    void theLinkOpensTheResultOfEachSubjectAndFallsBackToTheListOfReports() {
        UUID id = UUID.randomUUID();
        assertEquals("/practice/writing/submissions/" + id + "/result",
                AiResultReportNotice.resultPath(event("WRITING_SUBMISSION", id, null, "DISMISSED", null, 0, "n")));
        assertEquals("/practice/speaking/submissions/" + id + "/result",
                AiResultReportNotice.resultPath(event("SPEAKING_SUBMISSION", id, null, "DISMISSED", null, 0, "n")));
        assertEquals("/submission-history?tab=ai-reports",
                AiResultReportNotice.resultPath(event("ASSESSMENT_ESSAY", id, null, "DISMISSED", null, 0, "n")));
        assertEquals("/placement/results/" + id,
                AiResultReportNotice.resultPath(event("PLACEMENT_SPEAKING", id, id, "ACCEPTED", "SCORE", 0, "n")));
    }

    @Test
    void aMissingNoteLeavesTheNoteOutOfTheMailInsteadOfFailingIt() {
        var event = event("WRITING_SUBMISSION", UUID.randomUUID(), null, "DISMISSED", null, 0, null);

        assertEquals("", sentModel(event).get("note"));
    }

    @Test
    void aLearnerWhoSwitchedLearningMailOffGetsNoMailAndTheEventIsSettled() {
        when(repository.learningEnabled(learner)).thenReturn(false);
        var event = event("WRITING_SUBMISSION", UUID.randomUUID(), null, "ACCEPTED", "SCORE", 2, "Ghi chú");

        useCase.aiResultReportResolved(event);

        verify(sender, never()).send(any(), any());
        verify(deliveries, never()).recordSent(any(), any(), any());
    }

    @Test
    void theSameEventIsMailedOnce() {
        var event = event("WRITING_SUBMISSION", UUID.randomUUID(), null, "ACCEPTED", "SCORE", 2, "Ghi chú");
        when(deliveries.exists(event.eventId(), "ai-result-report-resolved")).thenReturn(true);

        useCase.aiResultReportResolved(event);

        verify(sender, never()).send(any(), any());
    }

    @Test
    void aLearnerWithoutAContactGetsNoMailAndTheEventIsSettled() {
        UUID stranger = UUID.randomUUID();
        var event = new AiResultReportResolvedV1(UUID.randomUUID(), UUID.randomUUID(), stranger, "WRITING_SUBMISSION",
                UUID.randomUUID(), null, "DISMISSED", null, 0, "Ghi chú", Instant.now());
        when(repository.findContact(stranger)).thenReturn(Optional.empty());

        useCase.aiResultReportResolved(event);

        verify(sender, never()).send(any(), any());
    }

    @Test
    void anEventThatBreaksTheContractSendsNothing() {
        var broken = event("WRITING_SUBMISSION", UUID.randomUUID(), null, "ACCEPTED", null, 0, "Ghi chú");

        assertThrows(IllegalArgumentException.class, () -> useCase.aiResultReportResolved(broken));
        assertThrows(IllegalArgumentException.class, () -> useCase.aiResultReportResolved(null));

        verify(sender, never()).send(any(), any());
    }
}
