package com.pages.controller;

import com.pages.dto.TrackingAnalyticsDto;
import com.pages.service.TrackingAnalyticsService;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/analytics/tracking")
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class TrackingAnalyticsController {

    private final TrackingAnalyticsService trackingAnalyticsService;

    @GetMapping
    public TrackingAnalyticsDto getAnalytics(
            @RequestParam(defaultValue = "30") int days
    ) {
        return trackingAnalyticsService.getAnalytics(days);
    }
}