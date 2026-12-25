package com.pages.event;


import com.pages.enums.NotificationType;

public record NotificationPushEvent(
        Long userId,
        NotificationType type,
        String titleKey,
        String messageKey,
        String targetUrl
) {
}