package com.ieltspath.notification.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Says at startup why learning mails are off when mail is switched on: {@link LearningMailGate} turns them off without a
 * word when a setting is missing (most often the unsubscribe secret), and their queues are then never declared. Only the
 * names of the missing settings are logged, never their values.
 */
@Slf4j
@Component
class LearningMailGateWarning {
    private final boolean enabled;
    private final String host;
    private final String from;
    private final String frontendBaseUrl;
    private final String unsubscribeSecret;

    LearningMailGateWarning(@Value("${notification.mail.enabled:false}") boolean enabled,
                            @Value("${spring.mail.host:}") String host,
                            @Value("${notification.mail.from:}") String from,
                            @Value("${notification.mail.frontend-base-url:}") String frontendBaseUrl,
                            @Value("${notification.mail.unsubscribe-secret:}") String unsubscribeSecret) {
        this.enabled = enabled;
        this.host = host;
        this.from = from;
        this.frontendBaseUrl = frontendBaseUrl;
        this.unsubscribeSecret = unsubscribeSecret;
    }

    @EventListener(ApplicationReadyEvent.class)
    void warnWhenLearningMailsAreOff() {
        List<String> missing = missing();
        if (!missing.isEmpty()) {
            log.warn("Mail is enabled but learning mails are off: missing {}", String.join(", ", missing));
        }
    }

    /** The environment variables still needed for learning mails; empty when they are on or mail is off altogether. */
    List<String> missing() {
        List<String> missing = new ArrayList<>();
        if (!enabled) return missing;
        if (blank(host)) missing.add("SMTP_HOST");
        if (blank(from)) missing.add("MAIL_FROM");
        if (blank(frontendBaseUrl)) missing.add("FRONTEND_BASE_URL");
        if (blank(unsubscribeSecret)) missing.add("NOTIFICATION_MAIL_UNSUBSCRIBE_SECRET");
        return missing;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
