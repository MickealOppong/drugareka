package com.pages.dto;

import com.pages.enums.TrackingEvent;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TrackingRequest {

    @NotNull
    private TrackingEvent event;

    @Size(max = 255)
    private String pagePath;

    @Size(max = 100)
    private String trafficSource;

    @Size(max = 100)
    private String campaign;

    @Size(max = 100)
    private String searchTerm;

    @Positive
    private Long listingId;

    @Positive
    private Long categoryId;
}