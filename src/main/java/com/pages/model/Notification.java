package com.pages.model;

import com.pages.enums.NotificationType;
import com.pages.util.LogEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "notifications",
        indexes = {
                @Index(name = "idx_notification_user_created",
                        columnList = "user_id, created_at"),
                @Index(name = "idx_notification_user_read",
                        columnList = "user_id, read_at"),
                @Index(name = "idx_notification_reference",
                        columnList = "reference_id")
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Notification extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "title_key", nullable = false, length = 150)
    private String titleKey;

    @Column(name = "message_key", nullable = false, length = 150)
    private String messageKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private NotificationType type;

    @Column(name = "reference_id", length = 100)
    private String referenceId;

    @Column(name = "target_url", length = 500)
    private String targetUrl;

    @Column(name = "read_at")
    private Instant readAt;

    public boolean isRead() {
        return readAt != null;
    }

    public void markAsRead() {
        if (readAt == null) {
            readAt = Instant.now();
        }
    }
}
