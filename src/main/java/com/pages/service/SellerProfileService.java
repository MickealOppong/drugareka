package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.*;
import com.pages.enums.AuditSource;
import com.pages.enums.PayoutStatus;
import com.pages.enums.SellerStatus;
import com.pages.exception.InvalidOperationException;
import com.pages.model.*;
import com.pages.repository.SellerPayoutRepo;
import com.pages.repository.SellerProfileRepo;
import com.pages.specs.SellerProfileSpec;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class SellerProfileService {


    @Value("${dac7.sales.count:30}")
    private static int DAC7_MAX_SALES_COUNT;

    @Value("${dac7.sales.gross-volume:8600}")
    private static int GROSS_VOLUME;

    @Value("${app.seller.order.cancellation-limit:3}")
    private static int ORDER_CANCELLATION_LIMIT;
    // PLATFORM PARAMETER CONSTANTS: Legal DAC7 threshold boundaries for EU consumer markets
    private static final BigDecimal DAC7_MAX_GROSS_VOLUME_PLN = new BigDecimal(GROSS_VOLUME); // Approx €2,000 equivalent


    private final SellerProfileRepo sellerProfileRepo;
    private final AppUserDetailsService appUserDetailsService;
    private final SellerPayoutRepo sellerPayoutRepo;
    private final MessageSource messageSource;
    private final BusinessAuditService businessAuditService;


    private SellerStatus getSellerStatus(String status) {
        String cleanStatus = status.trim().toUpperCase();
        return switch (cleanStatus) {
            case "ACTIVE" -> SellerStatus.ACTIVE;
            case "BLOCKED" -> SellerStatus.BLOCKED;
            case "PENDING" -> SellerStatus.PENDING;
            case "SUSPENDED" -> SellerStatus.SUSPENDED;
            default -> throw new IllegalArgumentException("Unknown seller status"+cleanStatus);
        };
    }

    public SellerProfile getSeller(Long id){
       return sellerProfileRepo.findById(id).orElse(null);
    }

    public Long totalSellers(Instant date){
        return sellerProfileRepo.countByCreatedAtBefore(date);
    }

    public SellerProfile findOrCreateSellerProfile(SellerProfileDto dto){
              return    sellerProfileRepo.findByUser(dto.getUser())
                         .orElseGet(()->{
                     SellerProfile profile = new SellerProfile(dto);
                     return sellerProfileRepo.save(profile);
                 });
    }

    public String getStripeAccountId(Jwt jwt){
        if(jwt==null){
            return null;
        }
        AppUser appUser =appUserDetailsService.getAppUserByUsername(jwt.getSubject());
        if ((appUser==null)){
            return null;
        }
        return sellerProfileRepo.findByUserId(appUser.getId()).map(SellerProfile::getStripeAccountId)
                .orElse(null);
    }

    @Transactional
    public boolean changeStatus(SellerProfileUpdate dto) {

        SellerProfile seller = sellerProfileRepo.findById(dto.getSellerId())
                .orElse(null);

        if (seller == null) {
            log.warn("Seller profile not found for seller id: {}", dto.getSellerId());
            return false;
        }

        SellerStatus oldStatus = seller.getStatus();
        SellerStatus newStatus = getSellerStatus(dto.getStatus());

        String oldReason = seller.getReason();
        String newReason = dto.getReason();

        // Avoid unnecessary updates and duplicate audit events.
        if (oldStatus == newStatus &&
                Objects.equals(oldReason, newReason)) {
            return true;
        }

        seller.setStatus(newStatus);
        seller.setReason(newReason);

        sellerProfileRepo.save(seller);

        Map<String, Object> metadata = new HashMap<>();

        metadata.put("sellerProfileId", seller.getId());
        metadata.put("sellerUserId", seller.getUser().getId());
        metadata.put("previousStatus", oldStatus != null ? oldStatus.name() : null);
        metadata.put("newStatus", newStatus.name());
        metadata.put("previousReason", oldReason);
        metadata.put("newReason", newReason);

        AuditEventCommand command = new AuditEventCommand(
                "SELLER_PROFILE",
                seller.getId().toString(),
                "SELLER_STATUS_CHANGED",
                oldStatus != null ? oldStatus.name() : null,
                newStatus.name(),
                AuditSource.ADMIN,
                "Seller account status changed from "
                        + oldStatus + " to " + newStatus,
                metadata,
                null,
                null,
                null
        );

        businessAuditService.record(command);

        log.info(
                "Seller status updated. Seller ID: {}, Previous: {}, New: {}",
                seller.getId(),
                oldStatus,
                newStatus
        );

        return true;
    }

    public SellerProfile getSellerProfile(Long userId){
        return sellerProfileRepo.findByUserId(userId).orElse(null);
    }

    public ListPageSellerProfile getSellers(String query,int page,int size){

        Pageable pageable = PageRequest.of(
                page == 0 ? 0 : page - 1,
                size,
                Sort.by(Sort.Direction.DESC, "createdAt")
        );


        Specification<SellerProfile> specification = Specification
                .where(SellerProfileSpec.matchesSearch(query));

       Page<SellerProfileResponse> sellers = sellerProfileRepo.findAll(specification,pageable)
               .map(sellerProfile -> {
                   return SellerProfileResponse.builder()
                           .sellerId(sellerProfile.getId())
                           .currentYearGrossVolumePln(sellerProfile.getCurrentYearGrossVolumePln())
                           .fullLegalName(sellerProfile.getFullLegalName())
                           .currentYearSalesCount(sellerProfile.getCurrentYearSalesCount())
                           .dac7FlaggedAt(sellerProfile.getDac7FlaggedAt())
                           .status(sellerProfile.getStatus().name())
                           .numberOfCancelledOrders(sellerProfile.getNumberOfCancelledOrders())
                           .identityVerified(sellerProfile.isIdentityVerified())
                           .verifiedAt(sellerProfile.getVerifiedAt())
                           .totalSales(sellerProfile.getTotalSales())
                           .stripeAccountId(sellerProfile.getStripeAccountId())
                           .stripeAccountUpdatedAt(sellerProfile.getStripeAccountUpdatedAt())
                           .stripeChargesEnabled(sellerProfile.isStripeChargesEnabled())
                           .stripePayoutsEnabled(sellerProfile.isStripePayoutsEnabled())
                           .totalSettlement(sellerProfile.getTotalSettlement())
                           .stripeTransfersStatus(sellerProfile.getStripeTransfersStatus())
                           .userId(sellerProfile.getUser().getId())
                           .stripeOnboardingComplete(sellerProfile.isStripeOnboardingComplete())
                           .build();
               });
       return ListPageSellerProfile.builder()
               .sellers(sellers.getContent())
               .accumulatedItems(getAccumulatedItemsFromPage(sellers.getNumber(),sellers.getSize(),sellers.getTotalElements()))
               .page(sellers.getNumber())
               .pageSize(sellers.getSize())
               .build();
    }


    public int getAccumulatedItemsFromPage(int currentPage,int pageSize,long totalElements){
        // 1. Calculate how many items exist up to the start boundary of the current page
        int itemsBeforeCurrentPage = currentPage * pageSize;

        // 2. Compute the exact remaining items left in the database for this page and beyond
        int remainingItems = (int)totalElements - itemsBeforeCurrentPage;

        // 3.  If remaining items are less than page size,
        // use the exact remainder; otherwise, add a full standard page size block.
        int accumulatedTotal;
        if (remainingItems < pageSize) {
            accumulatedTotal = itemsBeforeCurrentPage + remainingItems; // Caps exactly at TotalElements
        } else {
            accumulatedTotal = itemsBeforeCurrentPage + pageSize;       // Adds a standard full page block
        }
        return accumulatedTotal;
    }
    /**
     *
     * Aggregates total order lines, resolves multiple seller balances simultaneously without loop thrashing,
     * updates lifetime metrics, and dynamically computes calendar-year DAC7 tax compliance thresholds.
     */

    @Transactional
    public void updateSellerTotalSales(List<ListingOrderItem> orderItems) {
        if (orderItems == null || orderItems.isEmpty()) {
            return;
        }

        try {
            // Aggregate item sales by seller and track distinct orders.
            Map<Long, BigDecimal> sellerOrderTotals = new HashMap<>();
            Map<Long, Set<Long>> sellerOrderIds = new HashMap<>();

            for (ListingOrderItem item : orderItems) {
                if (item == null
                        || item.getSeller() == null
                        || item.getSeller().getId() == null
                        || item.getSellerPrice() == null
                        || item.getListingOrder() == null
                        || item.getListingOrder().getId() == null) {
                    continue;
                }

                Long sellerId = item.getSeller().getId();
                Long orderId = item.getListingOrder().getId();
                BigDecimal itemPrice = item.getSellerPrice();

                // Correctly add every item's price to the seller's total.
                sellerOrderTotals.merge(
                        sellerId,
                        itemPrice,
                        BigDecimal::add
                );

                // Count each order only once per seller within this call.
                sellerOrderIds
                        .computeIfAbsent(sellerId, id -> new HashSet<>())
                        .add(orderId);
            }

            if (sellerOrderTotals.isEmpty()) {
                return;
            }

            List<SellerProfile> profilesToUpdate = new ArrayList<>();

            for (Map.Entry<Long, BigDecimal> entry
                    : sellerOrderTotals.entrySet()) {

                Long sellerId = entry.getKey();
                BigDecimal aggregatedOrderTotal = entry.getValue();

                SellerProfile seller = sellerProfileRepo
                        .findByIdForUpdate(sellerId)
                        .orElseThrow(() ->
                                new InvalidOperationException(
                                        "Seller profile not found for ID: "
                                                + sellerId
                                )
                        );

                int distinctOrderCount = sellerOrderIds
                        .getOrDefault(sellerId, Collections.emptySet())
                        .size();

                log.info(
                        "Updating sales for seller {}: amount={} PLN, distinct orders={}",
                        sellerId,
                        aggregatedOrderTotal,
                        distinctOrderCount
                );

                // Lifetime sales volume.
                BigDecimal lifetimeSales = seller.getTotalSales() != null
                        ? seller.getTotalSales()
                        : BigDecimal.ZERO;

                seller.setTotalSales(
                        lifetimeSales.add(aggregatedOrderTotal)
                );

                // Current calendar-year sales metrics.
                int currentYearCount =
                        seller.getCurrentYearSalesCount() != null
                                ? seller.getCurrentYearSalesCount()
                                : 0;

                BigDecimal currentYearVolume =
                        seller.getCurrentYearGrossVolumePln() != null
                                ? seller.getCurrentYearGrossVolumePln()
                                : BigDecimal.ZERO;

                seller.setCurrentYearSalesCount(
                        currentYearCount + distinctOrderCount
                );

                seller.setCurrentYearGrossVolumePln(
                        currentYearVolume.add(aggregatedOrderTotal)
                );

                // DAC7 tracking threshold checks.
                if (!seller.isDac7Reportable()) {
                    boolean crossedSalesCount =
                            seller.getCurrentYearSalesCount()
                                    >= DAC7_MAX_SALES_COUNT;

                    boolean crossedVolumeLimit =
                            seller.getCurrentYearGrossVolumePln()
                                    .compareTo(DAC7_MAX_GROSS_VOLUME_PLN) >= 0;

                    if (crossedSalesCount || crossedVolumeLimit) {
                        log.warn(
                                "DAC7 review threshold reached for seller {}",
                                sellerId
                        );

                        seller.setDac7Reportable(true);
                        seller.setDac7FlaggedAt(Instant.now());
                    }
                }

                profilesToUpdate.add(seller);
            }

            sellerProfileRepo.saveAll(profilesToUpdate);

        } catch (InvalidOperationException e) {
            log.error(
                    "Failed to update seller sales accounting",
                    e
            );
            throw e;

        } catch (Exception e) {
            log.error(
                    "Unexpected failure updating seller sales accounting",
                    e
            );
            throw new InvalidOperationException(
                    "Could not update seller profiles due to an internal server error."
            );
        }
    }


    @Transactional
    public void updateSellerTotalSales(ListingOrderItem item) {
        if (item == null) {
            return ;
        }

        try {
            // STEP 1: Aggregate order financial splits by Seller ID to prevent multiple database hits

                // Protect arithmetic against uninstantiated null fee fields safely
                BigDecimal itemPrice = item.getSellerPrice() != null ? item.getSellerPrice() : BigDecimal.ZERO;
                BigDecimal shippingCost = item.getShippingCost() != null ? item.getShippingCost() : BigDecimal.ZERO;
                BigDecimal totalLineAmount = itemPrice.add(shippingCost);


            // STEP 2: Process each distinct vendor exactly once
           Long sellerId = item.getSeller().getId();
            SellerProfile seller = sellerProfileRepo.findByIdForUpdate(sellerId)
                    .orElseThrow(() -> new InvalidOperationException("Seller profile not found for user ID: " + sellerId));

            log.info("Financial System: Aggregating order funds for seller profile: {} [Amount: +{} zł]",
                    seller.getUser().getUsername(), totalLineAmount);

            // --- Update Lifetime Accounting Metrics ---
            BigDecimal currentLifetimeSales = seller.getTotalSales() != null ? seller.getTotalSales() : BigDecimal.ZERO;
            seller.setTotalSales(currentLifetimeSales.add(itemPrice));

            // --- Update Calendar-Year Regulatory Counters ---
            int currentYearCount = seller.getCurrentYearSalesCount() != null ? seller.getCurrentYearSalesCount() : 0;
            BigDecimal currentYearVolume = seller.getCurrentYearGrossVolumePln() != null ? seller.getCurrentYearGrossVolumePln() : BigDecimal.ZERO;

            seller.setCurrentYearSalesCount(currentYearCount + 1);
            seller.setCurrentYearGrossVolumePln(currentYearVolume.add(itemPrice));


            // STEP 4: Flush everything to your Railway instance in a single batch query!
            sellerProfileRepo.save(seller);

        } catch (InvalidOperationException e) {
            log.error("Validation Violation: Failed to match seller entities during accounting updates", e);
            throw e;
        } catch (Exception e) {
            log.error("Financial System Exception: Critical failure updating transaction rows", e);
            throw new InvalidOperationException("Could not update seller profiles due to an internal server error.");
        }
    }


    /**
     *  ACCOUNTING-GRADE REFUND ADJUSTMENT ENGINE
     * Processes transaction reversals safely by preserving historical gross numbers
     * and recording the return values within a transparent settlement deduction layer.
     */
    @Transactional
    public void updateSellerTotalPayoutWithRefund(
            ListingOrderItem orderItem,
            AuditSource auditSource,
            AuditActor auditActor
    ) {
        if (orderItem == null || orderItem.getSeller() == null) {
            log.error("Refund Engine: Aborting execution. Missing Order Item or Seller payload context.");
            return;
        }

        Long sellerUserId = orderItem.getSeller().getId();

        sellerProfileRepo.findById(sellerUserId).ifPresentOrElse(seller -> {
            log.warn("Refund Engine: Processing financial return transaction for Seller: {} [Order Item ID: {}]",
                    seller.getUser().getUsername(), orderItem.getId());

            BigDecimal itemPrice = orderItem.getSellerPrice() != null
                    ? orderItem.getSellerPrice()
                    : BigDecimal.ZERO;

            // Preserve historical gross values.
            BigDecimal currentSettlement = seller.getTotalSettlement() != null
                    ? seller.getTotalSettlement()
                    : BigDecimal.ZERO;

            BigDecimal previousSettlement = currentSettlement;
            BigDecimal newSettlement = currentSettlement.subtract(itemPrice);
            seller.setTotalSettlement(newSettlement);

            // Regulatory calendar-year tax adjustments.
            BigDecimal currentYearVolume = seller.getCurrentYearGrossVolumePln() != null
                    ? seller.getCurrentYearGrossVolumePln()
                    : BigDecimal.ZERO;

            BigDecimal previousYearVolume = currentYearVolume;
            BigDecimal newYearVolume;

            if (currentYearVolume.compareTo(itemPrice) >= 0) {
                newYearVolume = currentYearVolume.subtract(itemPrice);
            } else {
                newYearVolume = BigDecimal.ZERO;
            }

            seller.setCurrentYearGrossVolumePln(newYearVolume);

            // Update sales count.
            int currentSalesCount = seller.getCurrentYearSalesCount() != null
                    ? seller.getCurrentYearSalesCount()
                    : 0;

            int previousSalesCount = currentSalesCount;
            int newSalesCount;

            if (currentSalesCount >= 0) {
                newSalesCount = currentSalesCount - 1;
            } else {
                newSalesCount = 0;
            }

            seller.setCurrentYearSalesCount(newSalesCount);

            // Update cancelled orders count.
            long currentCancelledOrders = seller.getNumberOfCancelledOrders() != null
                    ? seller.getNumberOfCancelledOrders()
                    : 0L;

            long previousCancelledOrders = currentCancelledOrders;
            long newCancelledOrders = currentCancelledOrders + 1;

            seller.setNumberOfCancelledOrders(newCancelledOrders);


            seller.setNumberOfCancelledOrders(newCancelledOrders);

            boolean suspendSeller = newCancelledOrders >= ORDER_CANCELLATION_LIMIT;

            if (suspendSeller && seller.getStatus() != SellerStatus.SUSPENDED) {
                seller.setStatus(SellerStatus.SUSPENDED);

                log.warn(
                        "Seller account suspended after reaching {} cancelled orders. Seller ID: {}",
                        newCancelledOrders,
                        sellerUserId
                );
            }

            // Save seller profile.
            sellerProfileRepo.save(seller);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("orderItemId", orderItem.getId());
            metadata.put("orderNumber", orderItem.getListingOrder().getOrderNumber());
            metadata.put("refundAmount", itemPrice);
            metadata.put("previousTotalSettlement", previousSettlement);
            metadata.put("newTotalSettlement", newSettlement);
            metadata.put("previousYearGrossVolume", previousYearVolume);
            metadata.put("newYearGrossVolume", newYearVolume);
            metadata.put("previousYearSalesCount", previousSalesCount);
            metadata.put("newYearSalesCount", newSalesCount);
            metadata.put("previousCancelledOrders", previousCancelledOrders);
            metadata.put("newCancelledOrders", newCancelledOrders);
            metadata.put("sellerSuspended", suspendSeller);
            metadata.put("sellerStatus", seller.getStatus().name());
            metadata.put("suspensionThreshold", 3);
            AuditEventCommand command = new AuditEventCommand(
                    "SELLER_PROFILE",
                    sellerUserId.toString(),
                    "SELLER_PAYOUT_ADJUSTED_FOR_REFUND",
                    previousSettlement.toPlainString(),
                    newSettlement.toPlainString(),
                    auditSource,
                    "Seller financial settlement and annual sales figures adjusted following a refund",
                    metadata,
                    orderItem.getListingOrder().getOrderNumber(),
                    null,
                    null
            );

            if (auditActor == null) {
                businessAuditService.record(command);
            } else {
                businessAuditService.record(command, auditActor);
            }

            log.info("Refund Engine: Reversal successfully logged. Total Gross Sales preserved. Net Settlement adjusted down by -{} zł",
                    itemPrice);

        }, () -> {
            log.error("Refund Engine: Critical data desync. Seller Profile missing for User ID: {}", sellerUserId);
            throw new InvalidOperationException("Could not execute refund: Vendor profile reference structure missing.");
        });
    }


    public void updateSellerTotalPayoutWithOrderRefund(ListingOrder order){
        if(order.getItems().isEmpty()){
            return;
        }
        for(ListingOrderItem item : order.getItems()){
            updateSellerTotalPayoutWithRefund(
                    item,
                    AuditSource.SCHEDULED_TASK,
                    new AuditActor("SYSTEM", "SYSTEM")
            );
        }
    }


    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public BigDecimal outStandingPayout(Jwt jwt){
        if(jwt!=null){
            AppUser appUser = appUserDetailsService.getAppUserByUsername(jwt.getSubject());

            SellerProfile sellerProfile = sellerProfileRepo.findByUser(appUser).orElse(null);

            if(sellerProfile!=null){
                BigDecimal settlements = sellerProfile.getTotalSettlement()!=null?sellerProfile.getTotalSettlement():BigDecimal.ZERO;
              BigDecimal sales = sellerProfile.getTotalSales()!=null?sellerProfile.getTotalSales():BigDecimal.ZERO;

              BigDecimal chargeBacks = sellerPayoutRepo.findAllByStatus(PayoutStatus.CHARGE_BACK)
                      .stream().map(SellerPayout::getAmount).reduce(BigDecimal.ZERO,BigDecimal::add);

               return sales.add(settlements).add(chargeBacks);
            }
            return BigDecimal.ZERO;
        }
        return BigDecimal.ZERO;
    }
}
