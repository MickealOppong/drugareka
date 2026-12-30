package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.AuditEventCommand;
import com.pages.dto.ListPagePayout;
import com.pages.dto.ResponseDto;
import com.pages.dto.SellerPayoutResponse;
import com.pages.enums.AuditSource;
import com.pages.enums.PayoutStatus;
import com.pages.enums.ShipmentStatus;
import com.pages.model.*;
import com.pages.repository.SellerPayoutRepo;
import com.pages.repository.SellerProfileRepo;
import com.pages.repository.SellerShipmentRepo;
import com.pages.specs.PayoutSpecs;
import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.model.Event;
import com.stripe.model.Transfer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class SellerPayoutService {

    private final SellerPayoutRepo sellerPayoutRepo;
    private final AppUserDetailsService appUserDetailsService;
    private final SellerProfileRepo sellerProfileRepo;
    private final SellerShipmentRepo sellerShipmentRepo;
    private final BusinessAuditService businessAuditService;



    public List<SellerPayoutResponse> allPayouts(Jwt jwt){
        if(jwt==null){
            return null;
        }
       return sellerPayoutRepo.findAll().stream().map(payout->{
          return SellerPayoutResponse.builder()
                   .id(payout.getId())
                   .seller(payout.getSellerNameSnapshot())
                   .status(payout.getStatus())
                   .listingOrderItem(payout.getListingOrderItem().getId())
                   .orderNumber(payout.getListingOrderItem().getListingOrder().getOrderNumber())
                   .currency(payout.getCurrency())
                   .amount(payout.getAmount())
                   .build();
       }).toList();
    }



    public SellerPayout getSellerPayoutById(Long id){
        return sellerPayoutRepo.findById(id).orElse(null);
    }
    public List<SellerPayout> getPayoutsByStatus(PayoutStatus payoutStatus){
        return sellerPayoutRepo.findByStatus(payoutStatus);
    }

    public void save(SellerPayout sellerPayout){
        sellerPayoutRepo.save(sellerPayout);
    }

    @Transactional
    public void createPayouts(ListingOrder order) {

        if(order==null){
            return;
        }

        for(ListingOrderItem item :order.getItems()){

            BigDecimal payoutAmount =item.getSellerPrice();

            //seller name
            String sellerName = item.getSellerNameSnapshot();

            SellerPayout payout = SellerPayout.builder()
                    .listingOrderItem(item)
                    .seller(item.getSeller())
                    .amount(payoutAmount)
                    .sellerNameSnapshot(sellerName)
                    .currency("PLN")
                    .status(PayoutStatus.CREATED)
                    .build();

            sellerPayoutRepo.save(payout);
        }

    }

    @Transactional(readOnly = true)
    private ListPagePayout getMyPayouts(Long userId,String query,int page,int size){
        if(userId!=null){

            Pageable pageable = PageRequest.of(
                    page==0?page:page-1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Specification<SellerPayout> specification = Specification
                    .where(PayoutSpecs.hasSellerUserId(userId))
                    .and(PayoutSpecs.matchQuery(query));

          Page<SellerPayoutResponse> payouts= sellerPayoutRepo.findAll(specification,pageable).
                   map(sellerPayout->{
               return SellerPayoutResponse.builder()
                       .seller(sellerPayout.getSellerNameSnapshot())
                       .amount(sellerPayout.getAmount())
                       .id(sellerPayout.getId())
                       .transferId(sellerPayout.getTransferId())
                       .status(sellerPayout.getStatus())
                       .currency(sellerPayout.getCurrency())
                       .orderNumber(sellerPayout.getListingOrderItem().getListingOrder().getOrderNumber())
                       .listingOrderItem(sellerPayout.getListingOrderItem().getListingId())
                       .build();
           });
            return ListPagePayout.builder()
                    .payouts(payouts.getContent())
                    .totalPages(payouts.getTotalPages())
                    .page(payouts.getNumber())
                    .pageSize(payouts.getSize())
                    .accumulatedItems(getAccumulatedItemsFromPage(payouts.getNumber(),payouts.getSize(),payouts.getTotalElements()))
                    .totalElements(payouts.getTotalElements())
                    .build();
        }
        return ListPagePayout.builder().build();
    }

    @Transactional(readOnly = true)
    public ListPagePayout allPayouts(Jwt jwt,String query,int page,int size){
        if(jwt !=null){

            Pageable pageable = PageRequest.of(
                    page==0?page:page-1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Specification<SellerPayout> specification = Specification
                    .where(PayoutSpecs.matchQuery(query));

            Page<SellerPayoutResponse> payouts =sellerPayoutRepo.findAll(specification,pageable).
                    map(sellerPayout->{
                        return SellerPayoutResponse.builder()
                                .seller(sellerPayout.getSellerNameSnapshot())
                                .amount(sellerPayout.getAmount())
                                .id(sellerPayout.getId())
                                .status(sellerPayout.getStatus())
                                .currency(sellerPayout.getCurrency())
                                .transferId(sellerPayout.getTransferId())
                                .orderNumber(sellerPayout.getListingOrderItem().getListingOrder().getOrderNumber())
                                .listingOrderItem(sellerPayout.getListingOrderItem().getListingId())
                                .build();
                    });
            return ListPagePayout.builder()
                    .payouts(payouts.getContent())
                    .totalPages(payouts.getTotalPages())
                    .page(payouts.getNumber())
                    .accumulatedItems(getAccumulatedItemsFromPage(payouts.getNumber(),payouts.getSize(),payouts.getTotalElements()))
                    .pageSize(payouts.getSize())
                    .totalElements(payouts.getTotalElements())
                    .build();
        }
        return ListPagePayout.builder().build();
    }

    @Transactional(readOnly = true)
    public ListPagePayout payouts(Jwt jwt,String query,int page,int size){
        if(jwt!=null){
            AppUser appUser = appUserDetailsService.getAppUserByUsername(jwt.getSubject());

            return getMyPayouts(appUser.getId(),query,page,size);
        }
        return ListPagePayout.builder().build();
    }

    @Transactional
    public ResponseDto<Object> settleAmountDue(Jwt jwt,Long payoutId,String paidAt){
        if(jwt==null){
            return ResponseDto.<Object>builder()
                    .httpStatus(HttpStatus.FORBIDDEN.value())
                    .message("Not authorised")
                    .build();
        }
       SellerPayout payout= sellerPayoutRepo.findById(payoutId).orElse(null);


       if(payout!=null){

           ShipmentStatus shipmentStatus =sellerShipmentRepo.findByListingOrderItemId(payout.getListingOrderItem().getId())
                   .orElseThrow(()->new IllegalStateException("Item must be delivered befoe payout")).getShipmentStatus();

           if(!shipmentStatus.equals(ShipmentStatus.DELIVERED)){
               return ResponseDto.<Object>builder()
                       .httpStatus(HttpStatus.FORBIDDEN.value())
                       .message("Settlement can only be initiated for completed order")
                       .build();
           }

           payout.setStatus(PayoutStatus.PAID);
          LocalDate inputDate = LocalDate.parse(paidAt);
          Instant settlementDate =inputDate.atStartOfDay(ZoneId.systemDefault()).toInstant();

          payout.setPaidAt(settlementDate);
           SellerPayout updatedPayout = sellerPayoutRepo.save(payout);

          SellerProfile sellerProfile= sellerProfileRepo.findByUserId(payout.getSeller().getUser().getId()).orElse(null);

          if(sellerProfile!=null){
              BigDecimal outstanding = sellerProfile.getTotalSettlement()!=null?sellerProfile.getTotalSettlement():BigDecimal.ZERO;
              sellerProfile.setTotalSettlement(outstanding.add(updatedPayout.getAmount()));
              sellerProfileRepo.save(sellerProfile);
          }

           return ResponseDto.<Object>builder()
                   .httpStatus(HttpStatus.OK.value())
                   .data(true)
                   .message("Payment completed")
                   .build();
       }
        return ResponseDto.<Object>builder()
                .httpStatus(HttpStatus.BAD_REQUEST.value())
                .data(false)
                .message("Record does not exist")
                .build();
    }




    @Transactional
    public ResponseDto<Object> updateStatus(Jwt jwt, Long payoutId, String status) {
        if (jwt == null) {
            return ResponseDto.<Object>builder()
                    .httpStatus(HttpStatus.FORBIDDEN.value())
                    .message("Not authorised")
                    .build();
        }

        SellerPayout payout = sellerPayoutRepo.findById(payoutId).orElse(null);

        if (payout != null) {
            PayoutStatus previousStatus = payout.getStatus();
            PayoutStatus newStatus = getStatusFromString(status);

            payout.setStatus(newStatus);
            sellerPayoutRepo.save(payout);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("payoutId", payout.getId());
            metadata.put("sellerId", payout.getSeller() != null
                    ? payout.getSeller().getId()
                    : null);
            metadata.put("listingOrderItemId",
                    payout.getListingOrderItem() != null
                            ? payout.getListingOrderItem().getId()
                            : null);

            AuditActor adminActor = new AuditActor(
                    jwt.getSubject(),
                    "ADMIN"
            );

            AuditEventCommand auditCommand = new AuditEventCommand(
                    "SELLER_PAYOUT",
                    payout.getId().toString(),
                    "SELLER_PAYOUT_STATUS_UPDATED",
                    previousStatus != null ? previousStatus.name() : null,
                    newStatus != null ? newStatus.name() : null,
                    AuditSource.ADMIN,
                    "Administrator updated seller payout status",
                    metadata,
                    payout.getId().toString(),
                    null,
                    null
            );

            businessAuditService.record(auditCommand, adminActor);

            return ResponseDto.<Object>builder()
                    .httpStatus(HttpStatus.OK.value())
                    .data(true)
                    .message("Payment completed")
                    .build();
        }

        return ResponseDto.<Object>builder()
                .httpStatus(HttpStatus.BAD_REQUEST.value())
                .data(false)
                .message("Record does not exist")
                .build();
    }


    @Transactional
    public void updateStatus(
            OrderDispute orderDispute,
            AuditSource auditSource,
            AuditActor auditActor
    ) {
        if (orderDispute == null
                || orderDispute.getListingOrderItem() == null) {
            return;
        }

        Long orderItemId = orderDispute.getListingOrderItem().getId();

        sellerPayoutRepo
                .findByListingOrderItemIdAndPayoutStatusForUpdate(
                        orderItemId,
                        PayoutStatus.CHARGE_BACK
                )
                .ifPresent(payout -> {
                    PayoutStatus previousStatus = payout.getStatus();

                    payout.setStatus(PayoutStatus.PAID);
                    sellerPayoutRepo.save(payout);

                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("payoutId", payout.getId());
                    metadata.put("orderNumber", orderDispute.getOrderNumber());
                    metadata.put("orderDisputeId", orderDispute.getId());
                    metadata.put("orderItemId", orderItemId);

                    AuditEventCommand auditCommand = new AuditEventCommand(
                            "SELLER_PAYOUT",
                            payout.getId().toString(),
                            "SELLER_PAYOUT_CHARGEBACK_RELEASED",
                            previousStatus != null ? previousStatus.name() : null,
                            PayoutStatus.PAID.name(),
                            auditSource,
                            "Seller payout released after dispute resolution",
                            metadata,
                            orderDispute.getOrderNumber(),
                            null,
                            null
                    );

                    if (auditActor == null) {
                        businessAuditService.record(auditCommand);
                    } else {
                        businessAuditService.record(auditCommand, auditActor);
                    }
                });
    }


    public PayoutStatus getStatusFromString(String status){
        return switch (status.toLowerCase()){
            case "paid" ->PayoutStatus.PAID;
            case"created"->PayoutStatus.CREATED;
            case"processing"->PayoutStatus.PROCESSING;
            case"transferred"->PayoutStatus.TRANSFERRED;
            case "approved"->PayoutStatus.APPROVED;
            case "reversed"->PayoutStatus.REVERSED;
            case"refund"->PayoutStatus.REFUND;
            case"pending"->PayoutStatus.PENDING;
            case"failed"->PayoutStatus.FAILED;
            case "completed"->PayoutStatus.COMPLETED;
            default -> throw new IllegalStateException("Unexpected value: " + status.toLowerCase());
        };
    }

    public void createTotalRefund(ListingOrderItem orderItem) {

        if(orderItem!=null){

            BigDecimal refundAmount =orderItem.getSellerPrice();

            SellerPayout payout = SellerPayout.builder()
                    .listingOrderItem(orderItem)
                    .seller(orderItem.getSeller())
                    .sellerNameSnapshot(orderItem.getSellerNameSnapshot())
                    .amount(refundAmount.negate())
                    .currency("PLN")
                    .status(PayoutStatus.REFUND)
                    .build();

            sellerPayoutRepo.save(payout);
        }

    }

    @Transactional
    public void createServiceChargeDueToBuyerReturn(
            ListingOrderItem orderItem
    ) {

        if (orderItem == null) {
            throw new IllegalArgumentException(
                    "Order item cannot be null"
            );
        }

        BigDecimal serviceCharge = orderItem.getServiceCharge();

        if (serviceCharge == null ||
                serviceCharge.compareTo(BigDecimal.ZERO) <= 0) {
            log.info(
                    "No service charge to recover for order item {}",
                    orderItem.getId()
            );
            return;
        }

        // Prevent duplicate service charge recovery
        boolean alreadyCharged =
                sellerPayoutRepo.existsByListingOrderItemIdAndStatus(
                        orderItem.getId(),
                        PayoutStatus.CHARGE_BACK
                );

        if (alreadyCharged) {
            log.info(
                    "Service charge already recovered for order item {}",
                    orderItem.getId()
            );
            return;
        }

        SellerPayout payout = SellerPayout.builder()
                .listingOrderItem(orderItem)
                .seller(orderItem.getSeller())
                .sellerNameSnapshot(orderItem.getSellerNameSnapshot())
                .amount(serviceCharge.negate())
                .currency("PLN")
                .status(PayoutStatus.CHARGE_BACK)
                .build();

        sellerPayoutRepo.save(payout);

        log.info(
                "Service charge recovery of {} PLN recorded for seller {}",
                serviceCharge,
                orderItem.getSeller().getId()
        );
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

    public void createRefund(ListingOrderItem orderItem) {

        if(orderItem!=null){


            BigDecimal refundAmount =orderItem.getSellerPrice();

            SellerPayout payout = SellerPayout.builder()
                    .listingOrderItem(orderItem)
                    .seller(orderItem.getSeller())
                    .sellerNameSnapshot(orderItem.getSellerNameSnapshot())
                    .amount(refundAmount.negate())
                    .currency("PLN")
                    .status(PayoutStatus.REFUND)
                    .build();

            sellerPayoutRepo.save(payout);
        }

    }

    @Transactional
    public void handleTransferCreated(Event event) {

        Transfer transfer;

        try {
            transfer = (Transfer) event.getDataObjectDeserializer()
                    .deserializeUnsafe();
        } catch (EventDataObjectDeserializationException e) {
            throw new IllegalStateException(
                    "Could not deserialize transfer for event " + event.getId(), e
            );
        }

        if (transfer == null) {
            throw new IllegalStateException(
                    "Could not deserialize transfer for event " + event.getId()
            );
        }

        // Extract chargeback IDs from Stripe metadata: "[2, 5, 8]"
        String metadata = transfer.getMetadata() != null
                ? transfer.getMetadata().get("charge-back-ids")
                : null;

        if (metadata == null || metadata.isBlank()) {
            log.info("Transfer {} created without chargebacks to recoup.",
                    transfer.getId());
            return;
        }

        List<Long> chargeBackIds = Arrays.stream(
                        metadata.replace("[", "").replace("]", "").split(",")
                )
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .map(Long::valueOf)
                .toList();

        log.info("Stripe transfer created: {}, chargeback IDs: {}",
                transfer.getId(), chargeBackIds);

        // Recoup only the chargebacks included in this transfer.
        for (Long id : chargeBackIds) {

            SellerPayout chargeBackPayout = sellerPayoutRepo
                    .findByIdForUpdate(id)
                    .orElse(null);

            if (chargeBackPayout == null) {
                log.warn("Chargeback payout {} not found for transfer {}",
                        id, transfer.getId());
                continue;
            }

            if (chargeBackPayout.getStatus() != PayoutStatus.CHARGE_BACK) {
                continue;
            }

            chargeBackPayout.setStatus(PayoutStatus.RECOUPED);
            sellerPayoutRepo.save(chargeBackPayout);

            log.info("Chargeback payout {} recouped by transfer {}",
                    id, transfer.getId());
        }
    }

    @Transactional
    public void handleTransferReversed(Event event) {

        Transfer transfer;

        try {
            transfer = (Transfer) event.getDataObjectDeserializer()
                    .deserializeUnsafe();
        } catch (EventDataObjectDeserializationException e) {
            throw new IllegalStateException(
                    "Could not deserialize transfer for event " + event.getId(), e
            );
        }

        if (transfer == null) {
            throw new IllegalStateException(
                    "Could not deserialize transfer for event " + event.getId()
            );
        }

        String transferId = transfer.getId();

        SellerPayout sellerPayout = sellerPayoutRepo
                .findByTransferId(transferId)
                .orElseThrow(() -> new IllegalStateException(
                        "No associated SellerPayout for transfer: " + transferId
                ));

        // Ignore duplicate reversal events.
        if (sellerPayout.getStatus() == PayoutStatus.REVERSED) {
            return;
        }

        sellerPayout.setStatus(PayoutStatus.REVERSED);
        sellerPayoutRepo.save(sellerPayout);

        // Restore chargebacks recouped by this transfer.
        String metadata = transfer.getMetadata() != null
                ? transfer.getMetadata().get("charge-back-ids")
                : null;

        if (metadata == null || metadata.isBlank()) {
            return;
        }

        List<Long> chargeBackIds = Arrays.stream(
                        metadata.replace("[", "").replace("]", "").split(",")
                )
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .map(Long::valueOf)
                .toList();

        for (Long id : chargeBackIds) {

            SellerPayout chargeBackPayout = sellerPayoutRepo
                    .findByIdForUpdate(id)
                    .orElse(null);

            if (chargeBackPayout == null) {
                log.warn("Chargeback payout {} not found for reversed transfer {}",
                        id, transferId);
                continue;
            }

            if (chargeBackPayout.getStatus() == PayoutStatus.RECOUPED) {
                chargeBackPayout.setStatus(PayoutStatus.CHARGE_BACK);
                sellerPayoutRepo.save(chargeBackPayout);
            }
        }

        log.info("Transfer {} reversed. Associated chargebacks restored: {}",
                transferId, chargeBackIds);
    }
}
