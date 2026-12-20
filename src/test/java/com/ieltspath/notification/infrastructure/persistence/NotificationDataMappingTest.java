package com.ieltspath.notification.infrastructure.persistence;

import com.ieltspath.notification.domain.vo.NotificationData;
import org.junit.jupiter.api.Test;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationDataMappingTest {
    private final ResultSet row = mock(ResultSet.class);

    @Test
    void aTestResultNoticeKeepsItsAttemptSoTheBellOpensThatReport() throws SQLException {
        UUID attempt = UUID.randomUUID();
        when(row.getString("subject_type")).thenReturn("PLACEMENT");
        when(row.getObject("subject_id", UUID.class)).thenReturn(attempt);
        when(row.getObject("attempt_id", UUID.class)).thenReturn(attempt);
        assertThat(NotificationRepositoryAdapter.dataOf(row))
                .isEqualTo(new NotificationData(null, "PLACEMENT", attempt, attempt));
    }

    @Test
    void aNoticeAboutNoResultHasNoData() throws SQLException {
        assertThat(NotificationRepositoryAdapter.dataOf(row)).isNull();
    }
}
