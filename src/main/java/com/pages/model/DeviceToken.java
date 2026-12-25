package com.pages.model;

import com.pages.enums.DevicePlatform;
import com.pages.util.LogEntity;
import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(
        name = "device_tokens",
        indexes = {
                @Index(name = "idx_device_token_user",
                        columnList = "user_id"),
                @Index(name = "idx_device_token_active",
                        columnList = "is_active")
        },
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_device_token",
                        columnNames = "token"
                )
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceToken extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false,length = 2048)
    private String token;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DevicePlatform platform;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private boolean active = true;
    @Column(name = "language", nullable = false, length = 5)
    @Builder.Default
    private String language = "pl";



}
