package com.pages.repository;

import com.pages.enums.DevicePlatform;
import com.pages.model.DeviceToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeviceTokenRepo
        extends JpaRepository<DeviceToken, UUID> {

    Optional<DeviceToken> findByToken(String token);

    Optional<DeviceToken> findByTokenAndUserId(
            String token,
            Long userId
    );

    List<DeviceToken> findByUserIdAndActiveTrue(Long userId);

    List<DeviceToken> findByUserIdAndPlatformAndActiveTrue(
            Long userId,
            DevicePlatform platform
    );
}