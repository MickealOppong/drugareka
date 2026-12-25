package com.pages.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.*;
import com.pages.enums.NotificationType;
import com.pages.model.DeviceToken;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.NoSuchMessageException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class PushNotificationService {

    private static final int MAX_BATCH_SIZE = 500;

    private final DeviceTokenService deviceTokenService;
    private final MessageSource messageSource;
    private final FirebaseApp firebaseApp;

    public void sendPushNotification(
            Long userId,
            NotificationType type,
            String titleKey,
            String messageKey,
            String targetUrl
    ) {

        List<DeviceToken> devices =
                deviceTokenService.getActiveDevices(userId);

        if (devices.isEmpty()) {
            log.info("No active devices registered for user {}", userId);
            return;
        }

        Map<String, List<DeviceToken>> devicesByLanguage =
                devices.stream().collect(
                        Collectors.groupingBy(
                                device -> normalizeLanguage(device.getLanguage())
                        )
                );

        for (Map.Entry<String, List<DeviceToken>> entry :
                devicesByLanguage.entrySet()) {

            String language = entry.getKey();

            sendToLanguageGroup(
                    userId,
                    entry.getValue(),
                    type,
                    titleKey,
                    messageKey,
                    targetUrl,
                    Locale.forLanguageTag(language)
            );
        }
    }

    private void sendToLanguageGroup(
            Long userId,
            List<DeviceToken> devices,
            NotificationType type,
            String titleKey,
            String messageKey,
            String targetUrl,
            Locale locale
    ) {

        String title = resolveMessage(titleKey, locale);
        String message = resolveMessage(messageKey, locale);

        int successCount = 0;
        int failureCount = 0;

        for (int start = 0; start < devices.size(); start += MAX_BATCH_SIZE) {

            int end = Math.min(start + MAX_BATCH_SIZE, devices.size());

            List<DeviceToken> batch = devices.subList(start, end);

            List<String> tokens = batch.stream()
                    .map(DeviceToken::getToken)
                    .toList();

            MulticastMessage pushMessage = MulticastMessage.builder()
                    .addAllTokens(tokens)
                    .setNotification(
                            com.google.firebase.messaging.Notification.builder()
                                    .setTitle(title)
                                    .setBody(message)
                                    .build()
                    )
                    .putData("type", type.name())
                    .putData("title", title)
                    .putData("message", message)
                    .putData("targetUrl", targetUrl != null ? targetUrl : "")
                    .build();

            try {
                BatchResponse response =
                        FirebaseMessaging.getInstance(firebaseApp)
                                .sendEachForMulticast(pushMessage);

                List<SendResponse> responses = response.getResponses();

                successCount += response.getSuccessCount();
                failureCount += response.getFailureCount();

                for (int i = 0; i < responses.size(); i++) {

                    SendResponse sendResponse = responses.get(i);

                    if (!sendResponse.isSuccessful()) {

                        FirebaseMessagingException exception =
                                sendResponse.getException();

                        if (exception != null &&
                                exception.getMessagingErrorCode() ==
                                        MessagingErrorCode.UNREGISTERED) {

                            DeviceToken device = batch.get(i);

                            deviceTokenService.deactivateDevice(device.getId());

                            log.info(
                                    "Deactivated unregistered device token {}",
                                    device.getId()
                            );

                        } else {
                            log.warn(
                                    "Push notification failed for device {}",
                                    batch.get(i).getId(),
                                    exception
                            );
                        }
                    }
                }

            } catch (FirebaseMessagingException ex) {

                failureCount += batch.size();

                log.error(
                        "Failed to send notification batch to user {}",
                        userId,
                        ex
                );
            }
        }

        log.info(
                "Push notification delivery for user {} in {}: {} successful, {} failed",
                userId,
                locale.getLanguage(),
                successCount,
                failureCount
        );
    }

    private String resolveMessage(String key, Locale locale) {

        try {
            return messageSource.getMessage(key, null, locale);

        } catch (NoSuchMessageException ex) {

            try {
                return messageSource.getMessage(
                        key,
                        null,
                        Locale.forLanguageTag("pl")
                );

            } catch (NoSuchMessageException ignored) {
                log.warn("Missing notification translation key: {}", key);
                return key;
            }
        }
    }

    private String normalizeLanguage(String language) {
        return "pl".equalsIgnoreCase(language) ? "pl" : "en";
    }
}