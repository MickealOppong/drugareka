package com.pages.dto;

import com.pages.enums.NotificationType;
import lombok.Builder;

import java.time.Instant;
import java.util.UUID;

@Builder

public record NotificationResponse(
        UUID id,
        String title,
        String message,
        NotificationType type,
        String referenceId,
        String targetUrl,
        boolean read,
        Instant createdAt
) {
}