package com.ieltspath.notification.infrastructure;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LearningMailGateWarningTest {
    @Test
    void mailOnWithoutTheUnsubscribeSecretNamesTheSecret() {
        var warning = new LearningMailGateWarning(true, "mailpit", "no-reply@example.invalid", "http://localhost:5173", "");
        assertEquals(List.of("NOTIFICATION_MAIL_UNSUBSCRIBE_SECRET"), warning.missing());
    }

    @Test
    void everyMissingSettingIsNamed() {
        var warning = new LearningMailGateWarning(true, " ", null, "", null);
        assertEquals(List.of("SMTP_HOST", "MAIL_FROM", "FRONTEND_BASE_URL", "NOTIFICATION_MAIL_UNSUBSCRIBE_SECRET"),
                warning.missing());
    }

    @Test
    void nothingIsMissingWhenLearningMailsAreOnOrMailIsOff() {
        assertEquals(List.of(), new LearningMailGateWarning(true, "mailpit", "no-reply@example.invalid",
                "http://localhost:5173", "x".repeat(40)).missing());
        assertEquals(List.of(), new LearningMailGateWarning(false, "", "", "", "").missing());
    }
}
