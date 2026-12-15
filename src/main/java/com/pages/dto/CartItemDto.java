package com.pages.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class CartItemDto {


    private Long listingId;
    private BigDecimal price;
    private BigDecimal serviceCharge;
    private Instant reservedUntil;
    private Long inventoryId;
    private Long cartItemId;
    private String productName;
    private String image;
    private BigDecimal shipping;
    private Long sellerId;
    private Long quantity;
    private String shippingCostPayer;
}
