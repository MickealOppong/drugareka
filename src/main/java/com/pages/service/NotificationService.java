package com.pages.service;

import com.pages.enums.NotificationType;
import com.pages.event.NotificationPushEvent;
import com.pages.exception.NotificationNotFoundException;
import com.pages.model.Notification;
import com.pages.repository.NotificationRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepo notificationRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public Notification createNotification(
            Long userId,
            NotificationType type,
            String referenceId,
            String targetUrl,
            String titleKey,
            String messageKey
    ) {

        Notification notification = Notification.builder()
                .userId(userId)
                .type(type)
                .referenceId(referenceId)
                .targetUrl(targetUrl)
                .titleKey(titleKey)
                .messageKey(messageKey)
                .build();

        Notification savedNotification =
                notificationRepository.save(notification);

        eventPublisher.publishEvent(
                new NotificationPushEvent(
                        userId,
                        type,
                        titleKey,
                        messageKey,
                        targetUrl
                )
        );

        return savedNotification;
    }

    @Transactional(readOnly = true)
    public Page<Notification> getNotifications(
            Long userId,
            Pageable pageable
    ) {
        return notificationRepository
                .findByUserIdOrderByCreatedAtDesc(userId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<Notification> getUnreadNotifications(
            Long userId,
            Pageable pageable
    ) {
        return notificationRepository
                .findByUserIdAndReadAtIsNullOrderByCreatedAtDesc(
                        userId,
                        pageable
                );
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(Long userId) {
        return notificationRepository.countByUserIdAndReadAtIsNull(userId);
    }

    @Transactional
    public Notification markAsRead(UUID notificationId, Long userId) {

        Notification notification = notificationRepository
                .findByIdAndUserId(notificationId, userId)
                .orElseThrow(NotificationNotFoundException::new);

        notification.markAsRead();

        return notificationRepository.save(notification);
    }

    @Transactional
    public int markAllAsRead(Long userId) {
        return notificationRepository.markAllAsRead(
                userId,
                Instant.now()
        );
    }

    @Transactional
    public void deleteNotification(UUID notificationId, Long userId) {

        Notification notification = notificationRepository
                .findByIdAndUserId(notificationId, userId)
                .orElseThrow(NotificationNotFoundException::new);

        notificationRepository.delete(notification);
    }
}