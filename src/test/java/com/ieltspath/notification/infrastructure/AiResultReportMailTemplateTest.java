package com.ieltspath.notification.infrastructure;

import com.ieltspath.notification.application.MailTemplate;
import com.ieltspath.notification.application.RenderedMail;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The mail about an examiner's answer, rendered by the real templates: subject, outcome, note, link and escaping. */
class AiResultReportMailTemplateTest {
    private static final String LINK = "https://learn.example.test/learn/results/7f2f5c1e-0000-4000-8000-000000000001";
    private static final String UNSUBSCRIBE = "https://api.example.test/mail/unsubscribe?token=sample";

    private final ThymeleafMailTemplateRenderer renderer = new ThymeleafMailTemplateRenderer();

    private RenderedMail render(String note) {
        return renderer.render(MailTemplate.AI_RESULT_REPORT_RESOLVED, Map.of("displayName", "Nguyễn An",
                "outcome", "AI chấm sai điểm, đã hoàn 3 point.", "note", note, "actionLink", LINK,
                "unsubscribeLink", UNSUBSCRIBE));
    }

    @Test
    void theMailStatesTheOutcomeTheNoteAndLinksToTheResult() {
        RenderedMail mail = render("Cô đã chấm lại bài của em.");

        assertEquals("Giám khảo đã phản hồi báo cáo kết quả AI của bạn", mail.subject());
        for (String body : new String[] {mail.html(), mail.text()}) {
            assertTrue(body.contains("Nguyễn An"));
            assertTrue(body.contains("AI chấm sai điểm, đã hoàn 3 point."));
            assertTrue(body.contains("Cô đã chấm lại bài của em."));
            assertTrue(body.contains(LINK));
            assertTrue(body.contains(UNSUBSCRIBE));
        }
        assertTrue(mail.html().contains("href=\"" + LINK + "\""));
        assertTrue(mail.html().contains("IELTSPath"), "shared header");
        assertFalse(mail.text().contains("th:"), "no template markup leaks into the text");
    }

    @Test
    void theNoteIsEscapedInHtmlSoStaffTextCannotInjectMarkup() {
        RenderedMail mail = render("<script>alert(1)</script> & <b>đậm</b>");

        assertTrue(mail.html().contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; &lt;b&gt;đậm&lt;/b&gt;"));
        assertFalse(mail.html().contains("<script>"));
        assertFalse(mail.html().contains("<b>đậm</b>"));
        assertTrue(mail.text().contains("<script>alert(1)</script> & <b>đậm</b>"), "plain text is not markup");
    }

    @Test
    void aMailWithoutANoteOmitsTheNoteSection() {
        RenderedMail mail = render("");

        assertFalse(mail.html().contains("Lời nhắn của giám khảo"));
        assertFalse(mail.text().contains("Lời nhắn của giám khảo"));
        assertTrue(mail.text().contains("AI chấm sai điểm, đã hoàn 3 point."));
    }
}
