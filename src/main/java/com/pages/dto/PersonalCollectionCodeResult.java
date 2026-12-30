package com.pages.dto;

import com.pages.model.SellerShipment;

public record PersonalCollectionCodeResult(
        SellerShipment shipment,
        String code
) {}
