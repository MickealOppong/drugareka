package com.pages.dto;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.time.LocalDate;

@Data
public class ShipmentRequest {

    private Long shipmentId;

    private String comment;

    private String status;

    private String trackingNumber;

    private LocalDate createdAt;

    // Personal collection confirmation
    @Pattern(
            regexp = "^[0-9]{6}$",
            message = "The collection confirmation code must contain exactly six digits."
    )
    private String code;
}