package com.aionn.notification.infrastructure.listener;

import com.aionn.contracts.event.chat.MessageSentIntegrationEvent;
import com.aionn.notification.application.dto.notification.command.NotificationCommands;
import com.aionn.notification.application.service.NotificationDeliveryOrchestrator;
import com.aionn.notification.domain.model.Notification;
import com.aionn.notification.domain.valueobject.NotificationCategory;
import com.aionn.notification.domain.valueobject.NotificationChannel;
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
class ChatEventListenerTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @Mock
    private NotificationDeliveryOrchestrator orchestrator;

    private ChatEventListener listener;
    private List<Notification> queued;

    @BeforeEach
    void setUp() {
        listener = new ChatEventListener(orchestrator);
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
    void messageSentEnqueuesInAppChatNotificationForRecipient() {
        listener.on(new MessageSentIntegrationEvent("evt-1", "conv-1", "msg-1", "sender-1", "recipient-1",
                "Sender Name", "Hello there", NOW));

        NotificationCommands.SendByEvent command = captured();
        assertThat(command.userId()).isEqualTo("recipient-1");
        assertThat(command.eventType()).isEqualTo("chat.message-received");
        assertThat(command.category()).isEqualTo(NotificationCategory.CHAT);
        assertThat(command.channels()).containsExactly(NotificationChannel.IN_APP);
        assertThat(command.context())
                .containsEntry("eventId", "evt-1")
                .containsEntry("conversationId", "conv-1")
                .containsEntry("messageId", "msg-1")
                .containsEntry("senderId", "sender-1")
                .containsEntry("senderName", "Sender Name")
                .containsEntry("messagePreview", "Hello there");
    }

    @Test
    void nullSenderNameAndPreviewAreNormalisedToEmptyStrings() {
        listener.on(new MessageSentIntegrationEvent("evt-2", "conv-2", "msg-2", "sender-2", "recipient-2",
                null, null, NOW));

        assertThat(captured().context())
                .containsEntry("senderName", "")
                .containsEntry("messagePreview", "");
    }
}
