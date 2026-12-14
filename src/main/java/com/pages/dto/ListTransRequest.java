package com.pages.dto;

import com.pages.enums.ListingSource;
import com.pages.enums.ListingStatus;
import com.pages.model.InventoryItem;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ListTransRequest {

    private InventoryItem inventory;

    private ListingStatus listingStatus;

    private ListingSource listingSource;
}
