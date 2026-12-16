package com.pages.service;

import com.pages.dto.AdminDashboardDto;
import com.pages.dto.AdminDashboardStatsDto;
import com.pages.dto.AnalyticsDto;
import com.pages.dto.SellingActivityResponse;
import com.pages.enums.ListingStatus;
import com.pages.enums.OrderStatus;
import com.pages.model.*;

import lombok.RequiredArgsConstructor;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private final ListingTransactionService listingTransactionService;
    private final AppUserDetailsService appUserDetailsService;
    private final WishListService wishListService;
    private final ShipmentService shipmentService;
    private final SellerProfileService sellerProfileService;
    private final ListingOrderService listingOrderService;
    private final CategoryService categoryService;
    private final BrandService brandService;
    private final InventoryItemPriceService inventoryItemPriceService;

    // =========================================================
    // Utility methods
    // =========================================================

    private long safeCount(Long value) {
        return value != null ? value : 0L;
    }

    private BigDecimal safeAmount(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private long roundAmount(BigDecimal value) {
        return safeAmount(value)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    private BigDecimal calculatePercentageChange(
            long current,
            long previous
    ) {
        return calculatePercentageChange(
                BigDecimal.valueOf(current),
                BigDecimal.valueOf(previous)
        );
    }

    private BigDecimal calculatePercentageChange(
            BigDecimal current,
            BigDecimal previous
    ) {
        current = safeAmount(current);
        previous = safeAmount(previous);

        if (previous.signum() == 0) {
            return current.signum() == 0
                    ? BigDecimal.ZERO
                    : null;
        }

        return current.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous, 2, RoundingMode.HALF_UP);
    }

    private AdminDashboardStatsDto.StatDto buildStats(
            long current,
            long previous
    ) {
        return AdminDashboardStatsDto.StatDto.builder()
                .increase(current - previous)
                .previousTotal(previous)
                .total(current)
                .percentageChange(
                        calculatePercentageChange(current, previous)
                )
                .build();
    }

    private AdminDashboardStatsDto.StatDto buildMonetaryStats(
            BigDecimal current,
            BigDecimal previous
    ) {
        current = safeAmount(current);
        previous = safeAmount(previous);

        long currentRounded = roundAmount(current);
        long previousRounded = roundAmount(previous);

        return AdminDashboardStatsDto.StatDto.builder()
                .increase(currentRounded - previousRounded)
                .previousTotal(previousRounded)
                .total(currentRounded)
                .percentageChange(
                        calculatePercentageChange(current, previous)
                )
                .build();
    }

    private AdminDashboardStatsDto.StatDto buildStaticStats(
            long total
    ) {
        return AdminDashboardStatsDto.StatDto.builder()
                .increase(0L)
                .previousTotal(0L)
                .total(total)
                .percentageChange(BigDecimal.ZERO)
                .build();
    }

    // =========================================================
    // Seller profile
    // =========================================================

    private SellerProfile getSellerProfile(Jwt jwt) {

        if (jwt == null || jwt.getSubject() == null) {
            return null;
        }

        AppUser currentUser =
                appUserDetailsService.getAppUserByUsername(
                        jwt.getSubject()
                );

        if (currentUser == null) {
            return null;
        }

        return sellerProfileService.getSellerProfile(
                currentUser.getId()
        );
    }

    private long getSellerListingCount(
            SellerProfile sellerProfile
    ) {
        if (sellerProfile == null) {
            return 0L;
        }

        return safeCount(
                listingTransactionService
                        .getSellerPublishedListingCount(
                                sellerProfile.getId()
                        )
        );
    }

    // =========================================================
    // User dashboard
    // =========================================================

    @Transactional(readOnly = true)
    public AnalyticsDto dashboardAnalytics(Jwt jwt) {

        if (jwt == null) {
            return AnalyticsDto.builder()
                    .itemSoldCount(0L)
                    .ordersCount(0L)
                    .listingCount(0L)
                    .itemSoldCancelledCount(0L)
                    .wishlistCount(0L)
                    .outstandingPayout(BigDecimal.ZERO)
                    .awaitingShipmentCount(0L)
                    .build();
        }

        SellerProfile sellerProfile = getSellerProfile(jwt);

        BigDecimal outstandingPayout =
                sellerProfile != null
                        ? safeAmount(
                        sellerProfileService
                                .outStandingPayout(jwt)
                )
                        : BigDecimal.ZERO;

        return AnalyticsDto.builder()

                .itemSoldCount(
                        sellerProfile != null
                                ? safeCount(
                                listingOrderService
                                        .mySalesCount(jwt)
                        )
                                : 0L
                )

                .ordersCount(
                        safeCount(
                                listingOrderService
                                        .myPurchaseCount(jwt)
                        )
                )

                .listingCount(
                        getSellerListingCount(sellerProfile)
                )

                .itemSoldCancelledCount(
                        sellerProfile != null
                                ? safeCount(
                                listingOrderService
                                        .mySalesCancelledCount(jwt)
                        )
                                : 0L
                )

                .wishlistCount(
                        safeCount(
                                wishListService.getWishlistCount(jwt)
                        )
                )

                .outstandingPayout(outstandingPayout)

                .awaitingShipmentCount(
                        sellerProfile != null
                                ? safeCount(
                                shipmentService.myShipments(jwt)
                        )
                                : 0L
                )

                .build();
    }

    // =========================================================
    // Admin dashboard
    // =========================================================

    @Transactional(readOnly = true)
    public AdminDashboardDto adminDashboard(Jwt jwt) {

        if (jwt == null) {
            return AdminDashboardDto.builder().build();
        }

        Instant current = Instant.now();

        Instant previous = current.minus(
                30,
                ChronoUnit.DAYS
        );

        // -----------------------------------------------------
        // Users
        // -----------------------------------------------------

        long currentUsers = safeCount(
                appUserDetailsService.totalUsers(current)
        );

        long previousUsers = safeCount(
                appUserDetailsService.totalUsers(previous)
        );

        AdminDashboardStatsDto.StatDto usersStats =
                buildStats(currentUsers, previousUsers);

        // -----------------------------------------------------
        // Sellers
        // -----------------------------------------------------

        long currentSellers = safeCount(
                sellerProfileService.totalSellers(current)
        );

        long previousSellers = safeCount(
                sellerProfileService.totalSellers(previous)
        );

        AdminDashboardStatsDto.StatDto sellersStats =
                buildStats(currentSellers, previousSellers);

        // -----------------------------------------------------
        // Total listings
        // -----------------------------------------------------

        long currentListings = safeCount(
                listingTransactionService.totalListings(current)
        );

        long previousListings = safeCount(
                listingTransactionService.totalListings(previous)
        );

        AdminDashboardStatsDto.StatDto listingStats =
                buildStats(currentListings, previousListings);

        // -----------------------------------------------------
        // Published listings
        // -----------------------------------------------------

        long currentActiveListings = safeCount(
                listingTransactionService.totalActiveListings(
                        ListingStatus.PUBLISHED,
                        current
                )
        );

        long previousActiveListings = safeCount(
                listingTransactionService.totalActiveListings(
                        ListingStatus.PUBLISHED,
                        previous
                )
        );

        AdminDashboardStatsDto.StatDto activeListingStats =
                buildStats(
                        currentActiveListings,
                        previousActiveListings
                );

        // -----------------------------------------------------
        // Orders
        // -----------------------------------------------------

        long currentOrders = safeCount(
                listingOrderService.totalOrders(current)
        );

        long previousOrders = safeCount(
                listingOrderService.totalOrders(previous)
        );

        AdminDashboardStatsDto.StatDto ordersStats =
                buildStats(currentOrders, previousOrders);

        // -----------------------------------------------------
        // Sales
        // -----------------------------------------------------

        BigDecimal currentSales = safeAmount(
                listingOrderService.totalSales(
                        current,
                        OrderStatus.PAID
                )
        );

        BigDecimal previousSales = safeAmount(
                listingOrderService.totalSales(
                        previous,
                        OrderStatus.PAID
                )
        );

        AdminDashboardStatsDto.StatDto salesStats =
                buildMonetaryStats(currentSales, previousSales);

        // -----------------------------------------------------
        // Categories and brands
        // -----------------------------------------------------

        AdminDashboardStatsDto.StatDto categoryStats =
                buildStaticStats(
                        safeCount(categoryService.totalCategories())
                );

        AdminDashboardStatsDto.StatDto brandStats =
                buildStaticStats(
                        safeCount(brandService.totalBrand())
                );

        // -----------------------------------------------------
        // Recent registered users
        // -----------------------------------------------------

        List<AdminDashboardDto.RecentUserDto> recentUsers =
                appUserDetailsService
                        .getNewUsersCreated(previous, current)
                        .stream()
                        .map(user ->
                                AdminDashboardDto.RecentUserDto
                                        .builder()
                                        .role(user.getRoles())
                                        .id(user.getUserId())
                                        .name(
                                                user.getFirstName()
                                                        + " "
                                                        + user.getLastName()
                                        )
                                        .username(user.getEmail())
                                        .build()
                        )
                        .toList();

        // -----------------------------------------------------
        // Recent listings
        // -----------------------------------------------------

        List<AdminDashboardDto.RecentListingDto> recentListings =
                listingTransactionService
                        .getNewListings(previous, current)
                        .stream()
                        .map(this::mapRecentListing)
                        .toList();

        // -----------------------------------------------------
        // Dashboard statistics
        // -----------------------------------------------------

        AdminDashboardStatsDto stats =
                AdminDashboardStatsDto.builder()
                        .Sales(salesStats)
                        .orders(ordersStats)
                        .users(usersStats)
                        .sellers(sellersStats)
                        .listings(activeListingStats)
                        .brands(brandStats)
                        .categories(categoryStats)
                        .products(listingStats)
                        .build();

        return AdminDashboardDto.builder()
                .recentUsers(recentUsers)
                .recentListings(recentListings)
                .stats(stats)
                .build();
    }

    // =========================================================
    // Recent listing mapper
    // =========================================================

    private AdminDashboardDto.RecentListingDto mapRecentListing(
            ListingTransaction listing
    ) {
        InventoryItemPrice price =
                inventoryItemPriceService.getPrices(
                        listing.getInventory().getId()
                );

        return AdminDashboardDto.RecentListingDto.builder()

                .price(
                        price != null
                                ? safeAmount(price.getSellerNewPrice())
                                : BigDecimal.ZERO
                )

                .id(listing.getId())

                .status(listing.getListingStatus())

                .product(
                        listing.getInventory()
                                .getProductCatalog()
                                .getName()
                )

                .seller(
                        listing.getInventory()
                                .getSeller()
                                .getFullLegalName()
                )

                .build();
    }

    // =========================================================
    // Recent selling activities
    // =========================================================

    @Transactional(readOnly = true)
    public List<SellingActivityResponse> recentSellingActivities(
            Jwt jwt
    ) {
        List<SellingActivityResponse> activities =
                new ArrayList<>();

        if (jwt == null) {
            return activities;
        }

        SellerProfile sellerProfile = getSellerProfile(jwt);

        if (sellerProfile == null) {
            return activities;
        }

        // -----------------------------------------------------
        // Recent sale
        // -----------------------------------------------------

        ListingOrderItem orderItem =
                listingOrderService.getRecentSaleBySeller(
                        sellerProfile.getId()
                );

        if (orderItem != null) {

            activities.add(
                    SellingActivityResponse.builder()

                            .id(orderItem.getId())

                            .name(
                                    orderItem.getInventoryItem()
                                            .getProductCatalog()
                                            .getName()
                            )

                            .status(
                                    orderItem.getInventoryItem()
                                            .getStatus()
                                            .name()
                            )

                            .type("sold")

                            .path("/account/orders")

                            .build()
            );
        }

        // -----------------------------------------------------
        // Recent shipment
        // -----------------------------------------------------

        SellerShipment recentShipment =
                shipmentService.recentShipment(jwt);

        if (recentShipment != null) {

            activities.add(
                    SellingActivityResponse.builder()

                            .id(recentShipment.getId())

                            .name(
                                    recentShipment
                                            .getListingOrderItem()
                                            .getInventoryItem()
                                            .getProductCatalog()
                                            .getName()
                            )

                            .status(
                                    recentShipment
                                            .getShipmentStatus()
                                            .name()
                            )

                            .type("shipment")

                            .path("/account/shipments")

                            .build()
            );
        }

        // -----------------------------------------------------
        // Recent listing
        // -----------------------------------------------------

        ListingTransaction recentListing =
                listingTransactionService.recentListing(jwt);

        if (recentListing != null) {

            activities.add(
                    SellingActivityResponse.builder()

                            .id(recentListing.getId())

                            .name(
                                    recentListing.getInventory()
                                            .getProductCatalog()
                                            .getName()
                            )

                            .status(
                                    recentListing
                                            .getListingStatus()
                                            .name()
                            )

                            .type("active")

                            .path("/account/listings/me")

                            .build()
            );
        }

        return activities;
    }
}