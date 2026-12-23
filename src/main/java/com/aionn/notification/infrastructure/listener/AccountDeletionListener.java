package com.aionn.notification.infrastructure.listener;

import com.aionn.contracts.event.identity.AccountDeletedIntegrationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases notification data of a deleted account: delivery attempts (FK to notifications),
 * notifications, push device tokens and channel subscriptions.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountDeletionListener {

    private final JdbcTemplate jdbcTemplate;

    @EventListener
    @Transactional
    public void onAccountDeleted(AccountDeletedIntegrationEvent event) {
        String userId = event.userId();
        // Lock the user's notification rows first: a concurrent delivery-attempt insert takes a
        // foreign-key lock on the parent notification and will wait for this transaction instead
        // of racing the child delete / parent delete pair.
        jdbcTemplate.queryForList(
                "SELECT noti_id FROM notifications WHERE user_id = ? FOR UPDATE", String.class, userId);
        int attempts = jdbcTemplate.update(
                "DELETE FROM notification_delivery_attempts WHERE notification_id IN "
                        + "(SELECT noti_id FROM notifications WHERE user_id = ?)", userId);
        int notifications = jdbcTemplate.update("DELETE FROM notifications WHERE user_id = ?", userId);
        int tokens = jdbcTemplate.update("DELETE FROM device_tokens WHERE user_id = ?", userId);
        int subscriptions = jdbcTemplate.update(
                "DELETE FROM notification_subscriptions WHERE user_id = ?", userId);
        log.info("Account {} deleted: erased {} notifications, {} attempts, {} device tokens, {} subscriptions",
                userId, notifications, attempts, tokens, subscriptions);
    }
}
