package com.pages.model;

import com.pages.dto.*;
import com.pages.enums.ListingSource;
import com.pages.enums.ListingStatus;
import com.pages.util.LogEntity;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Entity
@Getter
@Setter
@Builder
@ToString
@AllArgsConstructor
@NoArgsConstructor
public class ListingTransaction extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;


    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inventory_item_id", nullable = false)
    @ToString.Exclude
    private InventoryItem inventory;


    @Column(name = "confirmation_token")
    private String confirmationToken;

    @Column(name = "confirmation_token_created_at")
    private Instant confirmationTokenCreatedAt;
    private Instant confirmationMessageSentAt;

    private String confirmationStatus;

    @Enumerated(EnumType.STRING)
    private ListingStatus listingStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ListingSource listingSource = ListingSource.SELF_SERVICE;

    public ListingTransaction(ListTransRequest dto) {
        this.inventory= dto.getInventory();
        this.listingSource = dto.getListingSource();
        this.listingStatus = dto.getListingStatus();
    }

    public static ListTransResponse toListTransResponse(ListingTransaction listing, List<MediaResponse> media,InventoryItemPrice priceDto,BigDecimal serviceCharge,BigDecimal shipmentCost) {

        CategoryResponse categoryResponse = CategoryResponse.builder()
                .name(listing.getInventory().getProductCatalog().getCategory().getName())
                .path(listing.getInventory().getProductCatalog().getCategory().getPath())
                .build();
        return ListTransResponse.builder()
                .listingId(listing.getId())
                .brand(listing.getInventory().getProductCatalog().getBrand().getName())
                .productId(listing.getInventory().getProductCatalog().getId())
                .productName(listing.getInventory().getProductCatalog().getName())
                .productDescription(listing.getInventory().getProductCatalog().getDescription())
                .category(categoryResponse)
                .productSlug(listing.getInventory().getProductCatalog().getSlug())
                .inventoryStatus(listing.getInventory().getStatus())
                .inventoryId(listing.getInventory().getId())
                .sku(listing.getInventory().getSku())
                .shipping(listing.getInventory().getDeliveryInfo())
                .personalCollectionAvailable(listing.getInventory().isPersonalCollectionAvailable())
                .collectionCity(listing.getInventory().getCollectionCity())
                .serviceCharge(serviceCharge)
                .quantity(listing.getInventory().getQuantity()!=null?listing.getInventory().getQuantity().toString():"1")
                .shippingCost(shipmentCost)
                .createdAt(listing.getCreatedAt())
                .productCondition(listing.getInventory().getProductCondition().getName())
                .listingStatus(listing.getListingStatus())
                .itemSize(listing.getInventory().getItemSize().name())
                .height(listing.getInventory().getHeight())
                .depth(listing.getInventory().getDepth())
                .width(listing.getInventory().getWidth())
                .productionYear(listing.getInventory().getProductionYear())
                .itemNumber(listing.getInventory().getItemNumber())
                .newPrice(priceDto.getSellerNewPrice())
                .oldPrice(priceDto.getSellerOldPrice())
                .isNegotiable(priceDto.getSellerNewPrice().compareTo(priceDto.getSellerMinPrice())>0)
                .sellerId(listing.getInventory().getSeller().getUser().getId())
                .media(media)
                .build();
    }

    public static ListTransResponse toListTransResponse(ListingTransaction listing, List<MediaResponse> media,InventoryItemPrice priceDto) {

        CategoryResponse categoryResponse = CategoryResponse.builder()
                .name(listing.getInventory().getProductCatalog().getCategory().getName())
                .path(listing.getInventory().getProductCatalog().getCategory().getPath())
                .build();
        return ListTransResponse.builder()
                .listingId(listing.getId())
                .brand(listing.getInventory().getProductCatalog().getBrand().getName())
                .productId(listing.getInventory().getProductCatalog().getId())
                .productName(listing.getInventory().getProductCatalog().getName())
                .productDescription(listing.getInventory().getProductCatalog().getDescription())
                .category(categoryResponse)
                .serviceCharge(priceDto.getServiceCharge())
                .productSlug(listing.getInventory().getProductCatalog().getSlug())
                .inventoryStatus(listing.getInventory().getStatus())
                .inventoryId(listing.getInventory().getId())
                .sku(listing.getInventory().getSku())
                .quantity(listing.getInventory().getQuantity()!=null?listing.getInventory().getQuantity().toString():"1")
                .shipping(listing.getInventory().getDeliveryInfo())
                .createdAt(listing.getCreatedAt())
                .personalCollectionAvailable(listing.getInventory().isPersonalCollectionAvailable())
                .collectionCity(listing.getInventory().getCollectionCity())
                .productCondition(listing.getInventory().getProductCondition().getName())
                .listingStatus(listing.getListingStatus())
                .itemSize(listing.getInventory().getItemSize().name())
                .height(listing.getInventory().getHeight())
                .depth(listing.getInventory().getDepth())
                .width(listing.getInventory().getWidth())
                .model(listing.getInventory().getModel())
                .productionYear(listing.getInventory().getProductionYear())
                .itemNumber(listing.getInventory().getItemNumber())
                .newPrice(priceDto.getSellerNewPrice())
                .oldPrice(priceDto.getSellerOldPrice())
                .isNegotiable(priceDto.getSellerNewPrice().compareTo(priceDto.getSellerMinPrice())>0)
                .sellerId(listing.getInventory().getSeller().getId())
                .media(media)
                .build();
    }


    public static ProductListResponse toProductListResponse(ListingTransaction listing, List<MediaResponse> media,InventoryItemPrice priceDto) {

        CategoryResponse categoryResponse = CategoryResponse.builder()
                .name(listing.getInventory().getProductCatalog().getCategory().getName())
                .path(listing.getInventory().getProductCatalog().getCategory().getPath())
                .build();
        return ProductListResponse.builder()
                .listingId(listing.getId())
                .brand(listing.getInventory().getProductCatalog().getBrand().getName())
                .productId(listing.getInventory().getProductCatalog().getId())
                .productName(listing.getInventory().getProductCatalog().getName())
                .productDescription(listing.getInventory().getProductCatalog().getDescription())
                .category(categoryResponse)
                .productSlug(listing.getInventory().getProductCatalog().getSlug())
                .inventoryStatus(listing.getInventory().getStatus())
                .inventoryId(listing.getInventory().getId())
                .sku(listing.getInventory().getSku())
                .personalCollectionAvailable(listing.getInventory().isPersonalCollectionAvailable())
                .collectionCity(listing.getInventory().getCollectionCity())
                .shipping(listing.getInventory().getDeliveryInfo())
                .createdAt(listing.getCreatedAt())
                .model(listing.getInventory().getModel())
                .serviceCharge(priceDto.getServiceCharge())
                .productCondition(listing.getInventory().getProductCondition().getName())
                .listingStatus(listing.getListingStatus())
                .quantity(listing.getInventory().getQuantity()!=null?listing.getInventory().getQuantity().toString():"1")
                .itemSize(listing.getInventory().getItemSize().name())
                .height(listing.getInventory().getHeight())
                .depth(listing.getInventory().getDepth())
                .width(listing.getInventory().getWidth())
                .productionYear(listing.getInventory().getProductionYear())
                .itemNumber(listing.getInventory().getItemNumber())
                .minPrice(priceDto.getSellerMinPrice())
                .newPrice(priceDto.getSellerNewPrice())
                .oldPrice(priceDto.getSellerOldPrice())
                .isNegotiable(priceDto.getSellerNewPrice().compareTo(priceDto.getSellerMinPrice())>0)
                .sellerId(listing.getInventory().getSeller().getId())
                .media(media)
                .build();
    }

    public static ProductListResponse toProductListResponse(ListingTransaction listing, List<MediaResponse> media,InventoryItemPrice priceDto,BigDecimal serviceCharge,BigDecimal shipmentCost) {

        CategoryResponse categoryResponse = CategoryResponse.builder()
                .name(listing.getInventory().getProductCatalog().getCategory().getName())
                .path(listing.getInventory().getProductCatalog().getCategory().getPath())
                .build();
        return ProductListResponse.builder()
                .listingId(listing.getId())
                .brand(listing.getInventory().getProductCatalog().getBrand().getName())
                .productId(listing.getInventory().getProductCatalog().getId())
                .productName(listing.getInventory().getProductCatalog().getName())
                .productDescription(listing.getInventory().getProductCatalog().getDescription())
                .category(categoryResponse)
                .productSlug(listing.getInventory().getProductCatalog().getSlug())
                .inventoryStatus(listing.getInventory().getStatus())
                .personalCollectionAvailable(listing.getInventory().isPersonalCollectionAvailable())
                .collectionCity(listing.getInventory().getCollectionCity())
                .inventoryId(listing.getInventory().getId())
                .sku(listing.getInventory().getSku())
                .serviceCharge(priceDto.getServiceCharge())
                .model(listing.getInventory().getModel())
                .shipping(listing.getInventory().getDeliveryInfo())
                .createdAt(listing.getCreatedAt())
                .quantity(listing.getInventory().getQuantity()!=null?listing.getInventory().getQuantity().toString():"1")
                .productCondition(listing.getInventory().getProductCondition().getName())
                .listingStatus(listing.getListingStatus())
                .itemSize(listing.getInventory().getItemSize().name())
                .height(listing.getInventory().getHeight())
                .depth(listing.getInventory().getDepth())
                .width(listing.getInventory().getWidth())
                .productionYear(listing.getInventory().getProductionYear())
                .itemNumber(listing.getInventory().getItemNumber())
                .minPrice(priceDto.getSellerMinPrice())
                .newPrice(priceDto.getSellerNewPrice())
                .oldPrice(priceDto.getSellerOldPrice())
                .serviceCharge(serviceCharge)
                .shippingCost(shipmentCost)
                .isNegotiable(priceDto.getSellerNewPrice().compareTo(priceDto.getSellerMinPrice())>0)
                .sellerId(listing.getInventory().getSeller().getId())
                .media(media)
                .build();
    }

    public static ListTransResponse toListTransResponse(ListingTransaction listing, MediaResponse media, InventoryItemPrice priceDto) {

        CategoryResponse categoryResponse = CategoryResponse.builder()
                .name(listing.getInventory().getProductCatalog().getCategory().getName())
                .path(listing.getInventory().getProductCatalog().getCategory().getPath())
                .build();

        return ListTransResponse.builder()
                .listingId(listing.getId())
                .brand(listing.getInventory().getProductCatalog().getBrand().getName())
                .productId(listing.getInventory().getProductCatalog().getId())
                .productCondition(listing.getInventory().getProductCondition().getSlug())
                .productName(listing.getInventory().getProductCatalog().getName())
                .productDescription(listing.getInventory().getProductCatalog().getDescription())
                .category(categoryResponse)
                .productSlug(listing.getInventory().getProductCatalog().getSlug())
                .inventoryStatus(listing.getInventory().getStatus())
                .sku(listing.getInventory().getSku())
                .createdAt(listing.getCreatedAt())
                .serviceCharge(priceDto.getServiceCharge())
                .shipping(listing.getInventory().getDeliveryInfo())
                .inventoryId(listing.getInventory().getId())
                .model(listing.getInventory().getModel())
                .listingStatus(listing.getListingStatus())
                .personalCollectionAvailable(listing.getInventory().isPersonalCollectionAvailable())
                .collectionCity(listing.getInventory().getCollectionCity())
                .sellerId(listing.getInventory().getSeller().getId())
                .newPrice(priceDto.getSellerNewPrice())
                .quantity(listing.getInventory().getQuantity()!=null?listing.getInventory().getQuantity().toString():"1")
                .oldPrice(priceDto.getSellerOldPrice())
                .isNegotiable(priceDto.getSellerNewPrice().compareTo(priceDto.getSellerMinPrice())>0)
                .itemSize(listing.getInventory().getItemSize().name())
                .media(List.of(media))
                .isNegotiable(priceDto.getSellerNewPrice().compareTo(priceDto.getSellerMinPrice())>0)
                .height(listing.getInventory().getHeight())
                .depth(listing.getInventory().getDepth())
                .width(listing.getInventory().getWidth())
                .productionYear(listing.getInventory().getProductionYear())
                .itemNumber(listing.getInventory().getItemNumber())
                .build();
    }
}
