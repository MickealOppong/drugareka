package com.pages.controller;

import com.pages.dto.*;
import com.pages.service.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/item")
@RequiredArgsConstructor
public class ProductController {


    private final InventoryItemService inventoryItemService;
    private final  InventoryItemPriceService inventoryItemPriceService;
    private final  ProductCatalogService productCatalogService;
    private final  ProductConditionService productConditionService;
    private final  BrandService brandService;
    private final  MediaService mediaService;
    private final  CategoryService categoryService;
    private final  AppUserDetailsService appUserDetailsService;
    private final  SellerProfileService sellerProfileService;
    private final  PricingService pricingService;
    private final  ListingTransactionService listingTransactionService;
    private final  MessageSource messageSource;



    @PreAuthorize("hasAuthority('ROLE_USER')")
    @PostMapping(value = "/listing",consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseDto<Object> addSellerItem(
            @AuthenticationPrincipal Jwt jwt,
            @ModelAttribute @Valid ProductData productData) {


        return listingTransactionService.addSellerProduct(jwt, productData);
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    @PostMapping(value = "/vip-listing",consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseDto<Object> addVipSellerItem(
            @AuthenticationPrincipal Jwt jwt,
            @ModelAttribute @Valid ProductData productData) {


        return listingTransactionService.addSellerProduct(jwt, productData);
    }


    @PostMapping("/make-offer")
    public ResponseDto<Object> buyerOffer(@AuthenticationPrincipal Jwt jwt, Long listingId, BigDecimal offer){
        return listingTransactionService.validateBuyerOffer(jwt,listingId,offer);
    }

    @GetMapping("/products/me")
    public ListPageDto myListings(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue = "1") Integer page
            ,@RequestParam Integer size,@RequestParam("query")String query){

        return listingTransactionService.myCatalogFeed(jwt,query,page,size);
    }

   // @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    @GetMapping("/products")
    public ListPageDto storeListing(@AuthenticationPrincipal Jwt jwt,@RequestParam Integer page,@RequestParam Integer size){
        return listingTransactionService.storeCatalogFeed(jwt,page,size);
    }




    @GetMapping("/categories")
    public List<CategoryResponse> allCategories(@RequestParam("page") int page,@RequestParam("size") int size,@RequestParam("query") String query){
        return categoryService.getAllCategoriesByPage(query,page,size);
    }


    @GetMapping("listing/{listingId}")
    public ProductListResponse getListItem(@AuthenticationPrincipal Jwt jwt
                                           ,Long listingId){
        return listingTransactionService.getProductById(jwt,listingId);
    }

    @GetMapping("/top6-categories")
    public List<CategoryResponse> top6StoreCategories(){
       return categoryService.top10Categories();
    }

    @GetMapping("/all-categories")
    public List<CategoryResponse> allStoreCategories(){

        return categoryService.getAllCategories();
    }


    //@PreAuthorize("hasAuthority('ROLE_ADMIN') || hasAuthority('ROLE_SELLER')")
    @PutMapping(value = "/listing/edit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public boolean editListing(
            @AuthenticationPrincipal Jwt jwt,
            @ModelAttribute @Valid ProductData productData) {

        return listingTransactionService.editSellerProduct(jwt, productData);
    }

    @DeleteMapping("/listing/delete")
    public void deleteListing(@AuthenticationPrincipal Jwt jwt,Long listingId){
        listingTransactionService.deleteListing(jwt,listingId);
    }


}

