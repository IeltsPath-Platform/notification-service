package com.ieltspath.notification.domain.exception;

public class NotificationNotFoundException extends RuntimeException {
    public NotificationNotFoundException() {
        super("Không tìm thấy thông báo");
    }
}
