package com.ieltspath.notification.infrastructure.push;

import com.ieltspath.notification.application.NotificationEventTypes;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PushCopyTest {
    @Test
    void everyStoredEventTypeHasItsOwnWording() {
        PushCopy fallback = PushCopy.forEventType(null);

        assertThat(NotificationEventTypes.ORDERED)
                .allSatisfy(eventType -> assertThat(PushCopy.forEventType(eventType)).isNotEqualTo(fallback));
    }

    @Test
    void nullAndUnknownEventTypesUseFallbackCopy() {
        PushCopy fallback = PushCopy.forEventType(null);

        assertThat(PushCopy.forEventType("unknown.event.v1")).isEqualTo(fallback);
        assertThat(fallback.title()).isEqualTo("IELTSPath");
        assertThat(fallback.body()).isEqualTo("Bạn có thông báo mới trên IELTSPath.");
    }

    @org.junit.jupiter.api.Test
    void aResultNoticeIsPushedInItsOwnWords() {
        var notice = new com.ieltspath.notification.domain.vo.Notification(java.util.UUID.randomUUID(), null,
                java.util.UUID.randomUUID(), com.ieltspath.notification.application.NotificationEventTypes.RESULT_READY,
                null, null, null, java.time.Instant.now(), null, "Đã có kết quả bài thi thử",
                "Kết quả bài thi thử \u201CMock 3\u201D đã có: band 6.0.", null);
        assertThat(PushCopy.forNotification(notice))
                .isEqualTo(new PushCopy("Đã có kết quả bài thi thử", "Kết quả bài thi thử \u201CMock 3\u201D đã có: band 6.0."));

        var older = new com.ieltspath.notification.domain.vo.Notification(java.util.UUID.randomUUID(), null,
                java.util.UUID.randomUUID(), com.ieltspath.notification.application.NotificationEventTypes.RESULT_READY,
                null, null, null, java.time.Instant.now(), null);
        assertThat(PushCopy.forNotification(older))
                .isEqualTo(PushCopy.forEventType(com.ieltspath.notification.application.NotificationEventTypes.RESULT_READY));
    }
}
