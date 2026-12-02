package com.ieltspath.notification.application;

import java.util.List;
import java.util.UUID;

/** Who the examiners are, read from user-service. */
public interface ExaminerRoster {
    /**
     * The ids of every active examiner. Throws when user-service cannot answer, so a digest run is skipped instead of
     * being sent to nobody.
     */
    List<UUID> activeExaminerIds();
}
