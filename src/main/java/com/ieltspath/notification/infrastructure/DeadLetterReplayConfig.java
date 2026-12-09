package com.ieltspath.notification.infrastructure;

import com.ieltspath.events.access.SubscriptionExpiryNoticeTopology;
import com.ieltspath.events.access.SubscriptionExpiryNoticeV1;
import com.ieltspath.events.library.LibraryMessaging;
import com.ieltspath.events.library.VocabularyReviewDueTopology;
import com.ieltspath.events.user.EmailVerificationRequestedTopology;
import com.ieltspath.events.user.GoogleAccountLinkedTopology;
import com.ieltspath.events.user.GoogleAccountUnlinkedTopology;
import com.ieltspath.events.user.PasswordChangedTopology;
import com.ieltspath.events.user.PasswordResetGoogleOnlyTopology;
import com.ieltspath.events.access.AccessMessaging;
import com.ieltspath.events.assessment.AssessmentMessaging;
import com.ieltspath.events.assessment.GradingCompletedTopology;
import com.ieltspath.events.assessment.GradingDueSoonTopology;
import com.ieltspath.events.assessment.GradingExpiryTopology;
import com.ieltspath.events.assessment.GradingOverdueTopology;
import com.ieltspath.events.assessment.GradingPoolWaitingTopology;
import com.ieltspath.events.assessment.GradingRequestedTopology;
import com.ieltspath.events.access.SubscriptionGrantedTopology;
import com.ieltspath.events.community.CommunityMessaging;
import com.ieltspath.events.learning.LearningMessaging;
import com.ieltspath.events.user.PasswordResetRequestedTopology;
import com.ieltspath.events.user.UserMessaging;
import com.ieltspath.events.messaging.DeadLetterReplayer;
import com.ieltspath.events.messaging.DeadLetterRoute;
import com.ieltspath.commonobservability.DeadLetterMeterBinder;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.stream.Collectors;

/** The dead-letter queues Notification consumes, and the queues their messages go back to when an operator replays them. */
@Configuration
public class DeadLetterReplayConfig {

    @Bean
    DeadLetterReplayer notificationDeadLetterReplayer(ConnectionFactory connectionFactory, AmqpAdmin amqpAdmin) {
        return new DeadLetterReplayer(connectionFactory, amqpAdmin, List.of(
                new DeadLetterRoute(GradingCompletedTopology.DLQ, GradingCompletedTopology.QUEUE, AssessmentMessaging.EXCHANGE, AssessmentMessaging.GRADING_COMPLETED_ROUTING_KEY),
                new DeadLetterRoute(GradingRequestedTopology.DLQ, GradingRequestedTopology.QUEUE, AssessmentMessaging.EXCHANGE, AssessmentMessaging.GRADING_REQUESTED_ROUTING_KEY),
                new DeadLetterRoute(GradingOverdueTopology.DLQ, GradingOverdueTopology.QUEUE, AssessmentMessaging.EXCHANGE, AssessmentMessaging.GRADING_OVERDUE_ROUTING_KEY),
                new DeadLetterRoute(GradingPoolWaitingTopology.DLQ, GradingPoolWaitingTopology.QUEUE,
                        AssessmentMessaging.EXCHANGE, AssessmentMessaging.GRADING_POOL_WAITING_ROUTING_KEY),
                new DeadLetterRoute(GradingExpiryTopology.DLQ, GradingExpiryTopology.QUEUE, AssessmentMessaging.EXCHANGE, AssessmentMessaging.GRADING_EXPIRY_ROUTING_KEY),
                new DeadLetterRoute(GradingDueSoonTopology.DLQ, GradingDueSoonTopology.QUEUE, AssessmentMessaging.EXCHANGE, AssessmentMessaging.GRADING_DUE_SOON_ROUTING_KEY),
                new DeadLetterRoute(SubscriptionGrantedTopology.DLQ, SubscriptionGrantedTopology.QUEUE, AccessMessaging.EXCHANGE, AccessMessaging.SUBSCRIPTION_GRANTED_ROUTING_KEY),
                new DeadLetterRoute(PasswordResetRequestedTopology.DLQ, PasswordResetRequestedTopology.QUEUE,
                        UserMessaging.EXCHANGE, UserMessaging.PASSWORD_RESET_REQUESTED_ROUTING_KEY),
                // A replay goes through Learning's exchange with the original routing key, which both consumers of the event
                // check; both are idempotent on the event id, so the other one ignores what it already handled.
                new DeadLetterRoute(AiResultReportResolvedTopology.DLQ, AiResultReportResolvedTopology.QUEUE,
                        LearningMessaging.EXCHANGE, LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY),
                new DeadLetterRoute(LearningMailTopology.AI_RESULT_REPORT_RESOLVED_QUEUE + ".dlq",
                        LearningMailTopology.AI_RESULT_REPORT_RESOLVED_QUEUE, LearningMessaging.EXCHANGE,
                        LearningMessaging.AI_RESULT_REPORT_RESOLVED_ROUTING_KEY),
                // Straight back to Notification's own queue: other consumers of the event must not see a replay.
                DeadLetterRoute.toQueue(SessionRevocationMessagingConfig.DEAD_LETTER_QUEUE,
                        SessionRevocationMessagingConfig.QUEUE),
                DeadLetterRoute.byOriginalRoutingKey(CommunityMessaging.NOTIFICATIONS_DLQ, CommunityMessaging.NOTIFICATIONS_QUEUE,
                        CommunityMessaging.EXCHANGE),
                // These listeners refuse a message whose routing key is not the event's, so the replay goes through the
                // source exchange. Other consumers of the event receive it again and ignore it by its id.
                new DeadLetterRoute(AssessmentResultReadyTopology.DLQ, AssessmentResultReadyTopology.QUEUE,
                        AssessmentMessaging.EXCHANGE, AssessmentMessaging.COMPLETED_ROUTING_KEY),
                new DeadLetterRoute(SubscriptionExpiryInboxTopology.DLQ, SubscriptionExpiryInboxTopology.QUEUE,
                        AccessMessaging.EXCHANGE, SubscriptionExpiryNoticeV1.EVENT_TYPE),
                new DeadLetterRoute(VocabularyReviewDueTopology.DLQ, VocabularyReviewDueTopology.QUEUE,
                        LibraryMessaging.EXCHANGE, LibraryMessaging.VOCABULARY_REVIEW_DUE_ROUTING_KEY),
                new DeadLetterRoute(mailDlq(LearningMailTopology.AI_RESULT_REPORT_CREATED_QUEUE),
                        LearningMailTopology.AI_RESULT_REPORT_CREATED_QUEUE, LearningMessaging.EXCHANGE,
                        LearningMessaging.AI_RESULT_REPORT_CREATED_ROUTING_KEY),
                // The rest do not read the routing key, so a replay goes straight back to the one queue that failed.
                DeadLetterRoute.toQueue(UserDeletionMessagingConfig.DEAD_LETTER_QUEUE, UserDeletionMessagingConfig.QUEUE),
                DeadLetterRoute.toQueue(PasswordResetGoogleOnlyTopology.DLQ, PasswordResetGoogleOnlyTopology.QUEUE),
                DeadLetterRoute.toQueue(PasswordChangedTopology.DLQ, PasswordChangedTopology.QUEUE),
                DeadLetterRoute.toQueue(EmailVerificationRequestedTopology.DLQ, EmailVerificationRequestedTopology.QUEUE),
                DeadLetterRoute.toQueue(GoogleAccountLinkedTopology.DLQ, GoogleAccountLinkedTopology.QUEUE),
                DeadLetterRoute.toQueue(GoogleAccountUnlinkedTopology.DLQ, GoogleAccountUnlinkedTopology.QUEUE),
                DeadLetterRoute.toQueue(SubscriptionExpiryNoticeTopology.DLQ, SubscriptionExpiryNoticeTopology.QUEUE),
                mailRoute(LearningMailTopology.CONTACT_QUEUE),
                mailRoute(LearningMailTopology.GRADING_COMPLETED_QUEUE),
                mailRoute(LearningMailTopology.GRADING_OVERDUE_QUEUE),
                mailRoute(LearningMailTopology.GRADING_DUE_SOON_QUEUE),
                mailRoute(LearningMailTopology.GRADING_REQUESTED_QUEUE),
                mailRoute(LearningMailTopology.ASSESSMENT_COMPLETED_QUEUE),
                mailRoute(LearningMailTopology.SUBSCRIPTION_GRANTED_QUEUE)));
    }

    private static String mailDlq(String queue) {
        return queue + ".dlq";
    }

    private static DeadLetterRoute mailRoute(String queue) {
        return DeadLetterRoute.toQueue(mailDlq(queue), queue);
    }

    @Bean
    MeterBinder notificationDeadLetterMetrics(DeadLetterReplayer replayer) {
        return new DeadLetterMeterBinder(replayer.routes().stream().map(DeadLetterRoute::deadLetterQueue).toList(),
                () -> replayer.counts().stream().collect(Collectors.toMap(
                        count -> count.deadLetterQueue(), count -> count.messages(), (left, right) -> right)));
    }
}
