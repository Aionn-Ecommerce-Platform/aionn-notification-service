package com.aionn.notification.infrastructure.listener;

import com.aionn.contracts.event.identity.EmailChangedIntegrationEvent;
import com.aionn.contracts.event.identity.PasswordChangedIntegrationEvent;
import com.aionn.contracts.event.identity.PasswordResetRequestedIntegrationEvent;
import com.aionn.contracts.event.identity.PhoneChangedIntegrationEvent;
import com.aionn.notification.application.dto.notification.command.NotificationCommands;
import com.aionn.notification.application.service.NotificationDeliveryOrchestrator;
import com.aionn.notification.domain.model.Notification;
import com.aionn.notification.domain.valueobject.NotificationCategory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdentityEventListenerTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @Mock
    private NotificationDeliveryOrchestrator orchestrator;

    private IdentityEventListener listener;
    private List<Notification> queued;

    @BeforeEach
    void setUp() {
        listener = new IdentityEventListener(orchestrator);
        queued = List.of(mock(Notification.class));
        when(orchestrator.enqueueByEvent(any())).thenReturn(queued);
    }

    private NotificationCommands.SendByEvent captured() {
        ArgumentCaptor<NotificationCommands.SendByEvent> captor =
                ArgumentCaptor.forClass(NotificationCommands.SendByEvent.class);
        verify(orchestrator).enqueueByEvent(captor.capture());
        verify(orchestrator).deliverQueuedAsync(queued);
        return captor.getValue();
    }

    @Test
    void passwordResetRequestedSendsSecurityNotificationWithTokenContext() {
        listener.on(new PasswordResetRequestedIntegrationEvent("evt-1", "user-1", "tok-1", NOW));

        NotificationCommands.SendByEvent command = captured();
        assertThat(command.userId()).isEqualTo("user-1");
        assertThat(command.eventType()).isEqualTo("identity.password-reset-requested");
        assertThat(command.category()).isEqualTo(NotificationCategory.SECURITY);
        assertThat(command.context())
                .containsEntry("eventId", "evt-1")
                .containsEntry("occurredAt", NOW.toString())
                .containsEntry("resetToken", "tok-1");
    }

    @Test
    void passwordChangedIncludesChannelHintWhenPresent() {
        listener.on(new PasswordChangedIntegrationEvent("evt-2", "user-2", "EMAIL", NOW));

        NotificationCommands.SendByEvent command = captured();
        assertThat(command.eventType()).isEqualTo("identity.password-changed");
        assertThat(command.context()).containsEntry("channelHint", "EMAIL");
    }

    @Test
    void passwordChangedWithoutChannelHintOmitsTheKey() {
        listener.on(new PasswordChangedIntegrationEvent("evt-3", "user-2", null, NOW));

        assertThat(captured().context()).doesNotContainKey("channelHint");
    }

    @Test
    void emailChangedCarriesOldAndNewEmail() {
        listener.on(new EmailChangedIntegrationEvent("evt-4", "user-4", "old@example.test", "new@example.test", NOW));

        NotificationCommands.SendByEvent command = captured();
        assertThat(command.eventType()).isEqualTo("identity.email-changed");
        assertThat(command.context())
                .containsEntry("oldEmail", "old@example.test")
                .containsEntry("newEmail", "new@example.test");
    }

    @Test
    void emailChangedWithNullValuesOmitsThoseKeys() {
        listener.on(new EmailChangedIntegrationEvent("evt-5", "user-4", null, null, NOW));

        assertThat(captured().context()).doesNotContainKeys("oldEmail", "newEmail");
    }

    @Test
    void phoneChangedCarriesOldAndNewPhone() {
        listener.on(new PhoneChangedIntegrationEvent("evt-6", "user-6", "0900000001", "0900000002", NOW));

        NotificationCommands.SendByEvent command = captured();
        assertThat(command.eventType()).isEqualTo("identity.phone-changed");
        assertThat(command.context())
                .containsEntry("oldPhone", "0900000001")
                .containsEntry("newPhone", "0900000002");
    }

    @Test
    void phoneChangedWithNullValuesOmitsThoseKeys() {
        listener.on(new PhoneChangedIntegrationEvent("evt-7", "user-6", null, null, NOW));

        assertThat(captured().context()).doesNotContainKeys("oldPhone", "newPhone");
    }
}
