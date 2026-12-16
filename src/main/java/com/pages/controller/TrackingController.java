package com.pages.controller;

import com.pages.dto.TrackingRequest;
import com.pages.service.TrackingService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/tracking")
public class TrackingController {

    private final TrackingService trackingService;

    @PostMapping("/event")
    public ResponseEntity<Void> track(
            @Valid @RequestBody TrackingRequest request
    ) {
        trackingService.track(request);

        return ResponseEntity.noContent().build();
    }
}