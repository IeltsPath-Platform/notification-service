package com.ieltspath.notification.infrastructure.push;

import com.ieltspath.events.community.CommunityEventTypes;
import com.ieltspath.notification.application.NotificationEventTypes;

public record PushCopy(String title, String body) {
    private static final PushCopy DEFAULT = new PushCopy("IELTSPath", "Bạn có thông báo mới trên IELTSPath.");

    /** A result notice says which test in its own words; every other notice uses the words of its type. */
    public static PushCopy forNotification(com.ieltspath.notification.domain.vo.Notification notification) {
        if ((NotificationEventTypes.RESULT_READY.equals(notification.eventType())
                || NotificationEventTypes.RESULT_AWAITING_EXAMINER.equals(notification.eventType()))
                && notification.title() != null && notification.body() != null) {
            return new PushCopy(notification.title(), notification.body());
        }
        return forEventType(notification.eventType());
    }

    public static PushCopy forEventType(String eventType) {
        if (eventType == null) return DEFAULT;
        return switch (eventType) {
            case CommunityEventTypes.POST_REACTED -> new PushCopy("IELTSPath", "Có người vừa bày tỏ cảm xúc về bài viết của bạn.");
            case CommunityEventTypes.POST_COMMENTED -> new PushCopy("IELTSPath", "Có người vừa bình luận về bài viết của bạn.");
            case CommunityEventTypes.COMMENT_REPLIED -> new PushCopy("IELTSPath", "Có người vừa trả lời bình luận của bạn.");
            case CommunityEventTypes.COMMENT_MENTIONED -> new PushCopy("IELTSPath", "Có người vừa nhắc đến bạn trong một bình luận.");
            case CommunityEventTypes.USER_FOLLOWED -> new PushCopy("IELTSPath", "Bạn có một người theo dõi mới.");
            case NotificationEventTypes.GRADING_COMPLETED -> new PushCopy("Bài của bạn đã được chấm", "Giáo viên đã chấm xong, mở IELTSPath để xem điểm và nhận xét.");
            case NotificationEventTypes.RESULT_READY -> new PushCopy("Đã có kết quả bài thi", "Kết quả bài thi của bạn đã sẵn sàng.");
            case NotificationEventTypes.RESULT_AWAITING_EXAMINER -> new PushCopy("Bài test đầu vào đang chờ giáo viên chấm", "Một phần bài đã được chuyển cho giáo viên. Bạn sẽ được báo khi có đủ kết quả.");
            case NotificationEventTypes.GRADING_OVERDUE -> new PushCopy("Bài chấm đang chậm", "Bài làm đang được chấm chậm hơn dự kiến.");
            case NotificationEventTypes.GRADING_CANCELLED -> new PushCopy("Yêu cầu chấm đã bị hủy", "Chưa có giáo viên chấm xong. Phí chấm bài (điểm hoặc lượt chấm) đã được hoàn lại cho bạn.");
            case NotificationEventTypes.GRADING_REQUESTED -> new PushCopy("Có bài mới cần chấm", "Một bài làm vừa được giao cho bạn chấm.");
            case NotificationEventTypes.GRADING_DUE_SOON -> new PushCopy("Bài chấm sắp đến hạn", "Một bài bạn đang chấm sắp hết hạn.");
            case NotificationEventTypes.SUBSCRIPTION_GRANTED -> new PushCopy("Gói học đã được kích hoạt", "Bạn đã có quyền truy cập nội dung của gói vừa kích hoạt.");
            case NotificationEventTypes.SUBSCRIPTION_EXPIRY_NOTICE -> new PushCopy("Gói học sắp hết hạn", "Gia hạn để không bị gián đoạn việc học.");
            case NotificationEventTypes.VOCABULARY_REVIEW_DUE -> new PushCopy("Đến giờ ôn từ vựng", "Bạn có từ vựng cần ôn hôm nay. Ôn ngay để nhớ lâu hơn.");
            case NotificationEventTypes.AI_RESULT_REPORT_RESOLVED -> new PushCopy("Giáo viên đã phản hồi báo cáo kết quả AI", "Mở IELTSPath để xem phản hồi của giáo viên.");
            default -> DEFAULT;
        };
    }
}
