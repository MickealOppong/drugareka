
package com.pages.controller;

import com.pages.enums.NotificationType;
import com.pages.service.PushNotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/test/push")
@RequiredArgsConstructor
public class PushTestController {

    private final PushNotificationService pushNotificationService;

    @PostMapping
    public ResponseEntity<String> sendTestPush(Authentication authentication) {

        // Temporarily replace this with your actual logged-in user ID.
        Long userId = 554L;

        pushNotificationService.sendPushNotification(
                userId,
                NotificationType.ORDER_SHIPPED,
                "push.test.title",
                "push.test.message",
                "/notifications"
        );

        return ResponseEntity.ok("Test push notification sent.");
    }
}
