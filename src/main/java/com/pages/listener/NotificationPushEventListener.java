package com.pages.listener;

import com.pages.event.NotificationPushEvent;
import com.pages.service.PushNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationPushEventListener {

    private final PushNotificationService pushNotificationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleNotificationPush(NotificationPushEvent event) {

        try {
            pushNotificationService.sendPushNotification(
                    event.userId(),
                    event.type(),
                    event.titleKey(),
                    event.messageKey(),
                    event.targetUrl()
            );

        } catch (Exception ex) {
            log.error(
                    "Failed to deliver push notification to user {}",
                    event.userId(),
                    ex
            );
        }
    }
}