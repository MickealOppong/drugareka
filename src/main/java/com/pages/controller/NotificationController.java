package com.pages.controller;

import com.pages.dto.NotificationResponse;
import com.pages.dto.RegisterDeviceRequest;
import com.pages.dto.UnregisterDeviceRequest;
import com.pages.model.AppUser;
import com.pages.model.Notification;
import com.pages.service.AppUserDetailsService;
import com.pages.service.DeviceTokenService;
import com.pages.service.NotificationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.UUID;
@Slf4j
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final DeviceTokenService deviceTokenService;
    private final AppUserDetailsService appUserDetailsService;
    private final MessageSource messageSource;

    /**
     * Returns the request language.
     * Polish is the default for missing or unsupported languages.
     */
    private Locale getCurrentLocale() {
        Locale locale = LocaleContextHolder.getLocale();

        if (locale != null
                && "en".equalsIgnoreCase(locale.getLanguage())) {
            return Locale.ENGLISH;
        }

        return Locale.forLanguageTag("pl");
    }

    /**
     * Resolves a localized message with a Polish fallback.
     */
    private String getMessage(String key, String defaultMessage) {
        return messageSource.getMessage(
                key,
                null,
                defaultMessage,
                getCurrentLocale()
        );
    }

    /**
     * Gets the authenticated user's ID.
     */
    private Long getCurrentUserId(Jwt jwt) {

        if (jwt == null
                || jwt.getSubject() == null
                || jwt.getSubject().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    getMessage(
                            "api.notification.auth.required",
                            "Wymagane jest uwierzytelnienie."
                    )
            );
        }

        String username = jwt.getSubject();

        AppUser appUser =
                appUserDetailsService.getAppUserByUsername(username);

        if (appUser == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage(
                            "api.notification.user.not_found",
                            "Nie znaleziono użytkownika."
                    )
            );
        }

        return appUser.getId();
    }

    /**
     * Validates pagination parameters.
     */
    private void validatePagination(int page, int size) {

        if (page < 0 || size < 1 || size > 50) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage(
                            "api.notification.pagination.invalid",
                            "Nieprawidłowe parametry paginacji."
                    )
            );
        }
    }

    /**
     * Gets all notifications for the authenticated user.
     */
    @GetMapping
    public ResponseEntity<Page<NotificationResponse>> getNotifications(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {

        Long userId = getCurrentUserId(jwt);

        validatePagination(page, size);

        Page<NotificationResponse> notifications =
                notificationService
                        .getNotifications(
                                userId,
                                PageRequest.of(page, size)
                        )
                        .map(this::toResponse);

        return ResponseEntity.ok(notifications);
    }

    /**
     * Gets unread notifications for the authenticated user.
     */
    @GetMapping("/unread")
    public ResponseEntity<Page<NotificationResponse>> getUnreadNotifications(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {

        Long userId = getCurrentUserId(jwt);

        validatePagination(page, size);

        Page<NotificationResponse> notifications =
                notificationService
                        .getUnreadNotifications(
                                userId,
                                PageRequest.of(page, size)
                        )
                        .map(this::toResponse);

        return ResponseEntity.ok(notifications);
    }

    /**
     * Gets the unread notification count.
     */
    @GetMapping("/unread/count")
    public ResponseEntity<Long> getUnreadCount(
            @AuthenticationPrincipal Jwt jwt
    ) {

        Long userId = getCurrentUserId(jwt);

        return ResponseEntity.ok(
                notificationService.getUnreadCount(userId)
        );
    }

    /**
     * Marks a notification as read.
     */
    @PatchMapping("/{notificationId}/read")
    public ResponseEntity<NotificationResponse> markAsRead(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID notificationId
    ) {

        Long userId = getCurrentUserId(jwt);

        Notification notification =
                notificationService.markAsRead(notificationId,userId);

        return ResponseEntity.ok(toResponse(notification));
    }

    /**
     * Marks all notifications as read.
     */
    @PatchMapping("/read-all")
    public ResponseEntity<Integer> markAllAsRead(
            @AuthenticationPrincipal Jwt jwt
    ) {

        Long userId = getCurrentUserId(jwt);

        return ResponseEntity.ok(
                notificationService.markAllAsRead(userId)
        );
    }

    /**
     * Deletes a notification.
     */
    @DeleteMapping("/{notificationId}")
    public ResponseEntity<Void> deleteNotification(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID notificationId
    ) {

        Long userId = getCurrentUserId(jwt);

        notificationService.deleteNotification(notificationId,userId);

        return ResponseEntity.noContent().build();
    }

    /**
     * Registers an Android or iOS device for push notifications.
     */
    @PostMapping("/devices")
    public ResponseEntity<Void> registerDevice(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody RegisterDeviceRequest request
    ) {
        log.info(
                "Registering device: {} language: {}",
                request.getPlatform(),
                request.getLanguage()
        );
        Long userId = getCurrentUserId(jwt);

        deviceTokenService.registerDevice(
                userId,
                request.getToken(),
                request.getPlatform(),
                request.getLanguage()
        );

        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /**
     * Unregisters a device from push notifications.
     */
    @DeleteMapping("/devices")
    public ResponseEntity<Void> unregisterDevice(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UnregisterDeviceRequest request
    ) {

        Long userId = getCurrentUserId(jwt);

        deviceTokenService.unregisterDevice(
                userId,
                request.getToken()
        );

        return ResponseEntity.noContent().build();
    }

    /**
     * Converts a notification entity into a localized response.
     */
    private NotificationResponse toResponse(Notification notification) {

        Locale locale = getCurrentLocale();

        String title = messageSource.getMessage(
                notification.getTitleKey(),
                null,
                "Powiadomienie",
                locale
        );

        String message = messageSource.getMessage(
                notification.getMessageKey(),
                null,
                "Masz nowe powiadomienie.",
                locale
        );

        return new NotificationResponse(
                notification.getId(),
                title,
                message,
                notification.getType(),
                notification.getReferenceId(),
                notification.getTargetUrl(),
                notification.isRead(),
                notification.getCreatedAt()
        );
    }
}