package com.pages.service;

import com.pages.enums.DevicePlatform;
import com.pages.exception.DeviceTokenNotFoundException;
import com.pages.model.DeviceToken;
import com.pages.repository.DeviceTokenRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeviceTokenService {

    private final DeviceTokenRepo deviceTokenRepository;

    @Transactional
    public DeviceToken registerDevice(
            Long userId,
            String token,
            DevicePlatform platform,
            String language
    ) {

        DeviceToken deviceToken = deviceTokenRepository.findByToken(token)
                .orElseGet(DeviceToken::new);

        deviceToken.setUserId(userId);
        deviceToken.setToken(token);
        deviceToken.setPlatform(platform);
        deviceToken.setLanguage(normalizeLanguage(language));
        deviceToken.setActive(true);

        return deviceTokenRepository.save(deviceToken);
    }

    @Transactional(readOnly = true)
    public List<DeviceToken> getActiveDevices(Long userId) {
        return deviceTokenRepository.findByUserIdAndActiveTrue(userId);
    }

    @Transactional(readOnly = true)
    public List<DeviceToken> getActiveDevices(
            Long userId,
            DevicePlatform platform
    ) {
        return deviceTokenRepository
                .findByUserIdAndPlatformAndActiveTrue(userId, platform);
    }

    @Transactional
    public void unregisterDevice(Long userId, String token) {

        DeviceToken deviceToken = deviceTokenRepository
                .findByTokenAndUserId(token, userId)
                .orElseThrow(DeviceTokenNotFoundException::new);

        deviceToken.setActive(false);

        deviceTokenRepository.save(deviceToken);
    }

    @Transactional
    public void deactivateDevice(UUID deviceTokenId) {

        deviceTokenRepository.findById(deviceTokenId)
                .ifPresent(deviceToken -> {
                    deviceToken.setActive(false);
                    deviceTokenRepository.save(deviceToken);
                });
    }

    private String normalizeLanguage(String language) {
        return "pl".equalsIgnoreCase(language) ? "pl" : "en";
    }
}