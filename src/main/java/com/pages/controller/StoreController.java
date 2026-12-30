package com.pages.controller;

import com.pages.dto.*;
import com.pages.service.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/store")
@RequiredArgsConstructor
public class StoreController {

    private final InventoryItemService inventoryItemService;
    private final InventoryItemPriceService inventoryItemPriceService;
    private final ProductCatalogService productCatalogService;
    private final ProductConditionService productConditionService;
    private final BrandService brandService;
    private final MediaService mediaService;
    private final CategoryService categoryService;
    private final AppUserDetailsService appUserDetailsService;
    private final SellerProfileService sellerProfileService;
    private final PricingService pricingService;
    private final ListingTransactionService listingTransactionService;
    private final WishListService wishListService;
    private final ListingOrderService listingOrderService;
    private final ShipmentService shipmentService;
    private final OrderReturnService orderReturnService;
    private final PaymentService paymentService;
    private final ListingEnquiryService listingEnquiryService;




    @GetMapping("/listings")
    public List<ListTransResponse>  getListings(@AuthenticationPrincipal Jwt jwt){
           return listingTransactionService.getProductListings();
    }

    @GetMapping("/all")
    public List<ConditionResponse> all(){
        return productConditionService.AllProductConditions();
    }

    @GetMapping("/brands")
    public List<BrandResponse >allBrandsByCategory(String category){
        return brandService.allBrands(category);
    }

    @GetMapping("/brands/all")
    public List<BrandResponse >allBrands(){
        return brandService.allBrands();
    }


    @GetMapping("/store-products")
    public List<ListTransResponse> activeStoreListings() {
        return listingTransactionService.getProductListings();
    }

    @GetMapping("/landing-listing")
    public List<ListTransResponse> landingListing() {
        return listingTransactionService.getShopLandingListing();
    }


    @GetMapping("/store-listing")
    public ListPageDto getStoreProductListing(@ModelAttribute QueryDto queryDto){
        return listingTransactionService.getMarketplaceCatalogFeed(queryDto);
    }

    @GetMapping("listing/{listingId}")
    public ProductListResponse getListItem(@RequestParam Long listingId){
        return   listingTransactionService.getProductById(listingId);
    }

    @GetMapping("listing/slug")
    public ListTransResponse getListingItemBySlug(@RequestParam Long id,@RequestParam String slug){
        return   listingTransactionService.getProductByListingSlug(id,slug);
    }

    @GetMapping("listings/seller")
    public List<ListTransResponse> getSellerListings(@RequestParam Long sellerId){
        return   listingTransactionService.getSellerListings(sellerId);
    }

    @GetMapping("/top6-categories")
    public List<CategoryResponse> top10StoreCategories(){
        return categoryService.top10Categories();
    }
    @GetMapping("/top12-categories")
    public List<CategoryResponse> top8StoreCategories(){
        return categoryService.top12Categories();
    }

    @GetMapping("/parent-categories")
    public List<CategoryResponse> allStoreCategories(){
        return categoryService.getAllParentCategories();
    }

    @GetMapping("/categories")
    public List<CategoryResponse> allCategories(){
        return categoryService.getAllCategories();
    }

    @PutMapping("/confirm-delivery")
    public ResponseEntity<Boolean> validateDelivery(@RequestParam("token") String token){
        return ResponseEntity.ok(listingOrderService.validateItemDelivery(token));
    }

    @GetMapping("/verify-confirmation")
    public ResponseEntity<Boolean> isAlreadyConfirmed(@RequestParam("token") String token){
        return ResponseEntity.ok(listingOrderService.isDeliveryConfirmedAlready(token));
    }

    @PutMapping("/confirm-return")
    public ResponseEntity<Boolean> validateReturnDelivery(@RequestParam("token") String token){
       return ResponseEntity.ok(shipmentService.validateAndProcessDelivery(token));
    }

    @GetMapping("/verify-return")
    public ResponseEntity<Boolean> isReturnAlreadyConfirmed(@RequestParam("token") String token){
        return ResponseEntity.ok(shipmentService.isItemReturnConfirmed(token));

    }


    @GetMapping("/category-tree")
    public List<CategoryTreeDto> allStoreCategoriesTree(){
        return categoryService.getCategoryTree();
    }







}
