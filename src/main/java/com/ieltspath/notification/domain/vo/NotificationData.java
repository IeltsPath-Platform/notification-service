package com.ieltspath.notification.domain.vo;

import java.util.UUID;

/**
 * What a client needs to open the result a notification is about: the reported AI result and, for an assessment essay,
 * its attempt ({@code attemptId} is null for the other subjects).
 */
public record NotificationData(UUID reportId, String subjectType, UUID subjectId, UUID attemptId) { }
