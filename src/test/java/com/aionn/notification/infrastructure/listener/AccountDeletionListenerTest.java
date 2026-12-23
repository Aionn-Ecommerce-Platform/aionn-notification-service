package com.aionn.notification.infrastructure.listener;

import com.aionn.contracts.event.identity.AccountDeletedIntegrationEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountDeletionListenerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @InjectMocks
    private AccountDeletionListener listener;

    @Test
    void erasesEveryNotificationTableForTheDeletedUser() {
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(Object[].class)))
                .thenReturn(List.of("noti-1"));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        listener.onAccountDeleted(new AccountDeletedIntegrationEvent(
                "evt-1", "user-1", Instant.parse("2026-12-23T10:00:00Z")));

        ArgumentCaptor<String> lockSql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> lockArgs = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).queryForList(lockSql.capture(), eq(String.class), lockArgs.capture());
        assertThat(lockSql.getValue()).contains("SELECT noti_id FROM notifications")
                .contains("FOR UPDATE");
        assertThat(lockArgs.getValue()).containsExactly("user-1");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, times(4)).update(sql.capture(), args.capture());
        List<String> statements = sql.getAllValues();
        assertThat(statements).hasSize(4);
        assertThat(statements.get(0)).contains("notification_delivery_attempts").contains("user_id = ?");
        assertThat(statements.get(1)).contains("DELETE FROM notifications");
        assertThat(statements.get(2)).contains("device_tokens");
        assertThat(statements.get(3)).contains("notification_subscriptions");
        for (Object[] argument : args.getAllValues()) {
            assertThat(argument).containsExactly("user-1");
        }
    }
}
