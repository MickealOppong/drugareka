package com.pages.service;

import com.pages.dto.*;
import com.pages.enums.*;
import com.pages.event.NotificationPushEvent;
import com.pages.exception.InvalidOperationException;
import com.pages.model.*;
import com.pages.repository.NotificationRepo;
import com.pages.repository.ReturnShipmentRepo;
import com.pages.repository.SellerShipmentRepo;
import com.pages.repository.SellerShipmentTokenRepo;
import com.pages.specs.SellerShipmentSpecs;
import com.pages.util.UtilService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentService {

    private final SellerShipmentRepo sellerShipmentRepo;
    private final AppUserDetailsService appUserDetailsService;
    private final SellerProfileService sellerProfileService;
    private final EmailNotificationService emailNotificationService;
    private final ListingOrderService listingOrderService;
    private final ReturnShipmentRepo returnShipmentRepo;
    private final MessageSource messageSource;
    private final PackageConfigurationService packageConfigurationService;
    private final SellerShipmentTokenRepo sellerShipmentTokenRepo;
    private final OrderReturnService orderReturnService;
    private final NotificationRepo notificationRepository;
    private final ApplicationEventPublisher eventPublisher;

    public SellerShipment findOrCreateShipment(ListingOrderItem listingOrderItem) {
        return sellerShipmentRepo.findByListingOrderItemId(listingOrderItem.getId())
                .orElseGet(() -> {
                    SellerShipment shipment = SellerShipment.builder()
                            .listingOrderItem(listingOrderItem)
                            .seller(listingOrderItem.getSeller())
                            .deliveredAt(null)
                            .shippingMethod(listingOrderItem.getListingOrder().getShippingMethod())
                            .itemSize(listingOrderItem.getInventoryItem().getItemSize())
                            .shippingAddress(listingOrderItem.getListingOrder().getShippingAddress())
                            .shipmentStatus(ShipmentStatus.CREATED)
                            .shippedAt(null)
                            .build();
                    return sellerShipmentRepo.save(shipment);
                });
    }



    @Transactional
    public void createShipment(List<ListingOrderItem> listingOrderItem) {
        listingOrderItem.forEach(item -> {
            SellerShipment shipment = SellerShipment.builder()
                    .listingOrderItem(item)
                    .seller(item.getSeller())
                    .deliveredAt(null)
                    .shippingMethod(item.getShippingMethod())
                    .itemSize(item.getInventoryItem().getItemSize())
                    .shippingAddress(item.getListingOrder().getShippingAddress())
                    .shipmentStatus(ShipmentStatus.AWAITING_SHIPMENT)
                    .shippedAt(null)
                    .build();
            sellerShipmentRepo.save(shipment);
        });
    }

    @Transactional
    public void createReturnShipment(OrderDispute orderDispute) {

        if (orderDispute == null || orderDispute.getId() == null) {
            throw new InvalidOperationException("Invalid return dispute.");
        }

        ReturnShipment existingShipment = returnShipmentRepo
                .findByOrderDispute(orderDispute)
                .orElse(null);

        if (existingShipment != null) {
            log.info(
                    "Return shipment already exists for dispute ID: {}. Skipping creation.",
                    orderDispute.getId()
            );
            return;
        }

        log.info(
                "Creating return shipment for dispute ID: {}",
                orderDispute.getId()
        );

        if (orderDispute.getListingOrderItem() == null) {
            throw new InvalidOperationException(
                    "Cannot create return shipment without an order item."
            );
        }

        ListingOrderItem originalOrderItem = orderDispute.getListingOrderItem();
        ListingOrder originalOrder = originalOrderItem.getListingOrder();

        if (originalOrder == null) {
            throw new InvalidOperationException(
                    "Order item has no associated order."
            );
        }

        Long orderItemId = originalOrderItem.getId();

        SellerShipment sellerShipment = sellerShipmentRepo
                .findByListingOrderItemId(orderItemId)
                .orElse(null);

        if (sellerShipment == null) {
            log.warn(
                    "Return shipment could not be created: no seller shipment found for order item {}",
                    orderItemId
            );
            return;
        }

        String sellerAddress = sellerShipment.getCollectionAddress();

        if (sellerAddress == null || sellerAddress.isBlank()) {
            throw new InvalidOperationException(
                    "Seller collection address is unavailable."
            );
        }

        ReturnShipment itemShipment = ReturnShipment.builder()
                .orderDispute(orderDispute)
                .itemSize(originalOrderItem.getItemSize())
                .sellerReturnAddress(sellerAddress)
                .buyerAddress(originalOrder.getShippingAddress())
                .shipmentStatus(ShipmentStatus.AWAITING_SHIPMENT)
                .build();

        returnShipmentRepo.save(itemShipment);

        log.info(
                "Return shipment created successfully for dispute ID: {}",
                orderDispute.getId()
        );
    }

    @Transactional(readOnly = true)
    private ListPageShipment sellerShipments(Jwt jwt,String query, Integer page, Integer size) {
        if (jwt != null) {
            AppUser appUser = appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            SellerProfile seller = sellerProfileService.getSellerProfile(appUser.getId());

            if(seller==null){
                return ListPageShipment.builder()
                        .shipments(List.of())
                        .totalPages(0)
                        .page(0)
                        .totalElements(0)
                        .pageSize(0)
                        .build();
            }

            Pageable pageable = PageRequest.of(
                    page == 0 ? page : page - 1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Specification<SellerShipment> specification = Specification
                    .where(SellerShipmentSpecs.hasSellerId(seller.getId()))
                    .and(SellerShipmentSpecs.matchQuery(query));

            Page<ShipmentResponse> shipments = sellerShipmentRepo.findAll(specification, pageable)
                    .map(shipment ->

                            ShipmentResponse.builder()
                            .id(shipment.getId())
                            .orderNumber(shipment.getListingOrderItem().getListingOrder().getOrderNumber())
                            .deliveredAt(shipment.getDeliveredAt())
                            .deliveryAddress(shipment.getShippingAddress())
                            .listingOrderId(shipment.getListingOrderItem().getListingId())
                            .seller("Private person")
                            .confirmationStatus(shipment.getSellerShipmentToken().getShipmentConfirmationStatus()!=null?shipment.getSellerShipmentToken().getShipmentConfirmationStatus().name():null)
                            .shippedAt(shipment.getShippedAt())
                            .trackingNumber(shipment.getTrackingNumber())
                            .itemSize(shipment.getItemSize().name())
                            .status(shipment.getShipmentStatus())
                            .build());

            return ListPageShipment.builder()
                    .shipments(shipments.getContent())
                    .totalPages(shipments.getTotalPages())
                    .page(shipments.getNumber())
                    .totalElements(shipments.getTotalElements())
                    .pageSize(shipments.getSize())
                    .build();
        }
        return ListPageShipment.builder().build();
    }

    @Transactional(readOnly = true)
    private ListPageShipment buyerShipments(Jwt jwt, Integer page, Integer size) {
        if (jwt != null) {
            AppUser appUser = appUserDetailsService.getAppUserByUsername(jwt.getSubject());

            Pageable pageable = PageRequest.of(
                    page == 0 ? page : page - 1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Page<ShipmentResponse> shipments = returnShipmentRepo.findByOrderDisputeListingOrderItemListingOrderBuyer(appUser, pageable)
                    .map(shipment -> {
                        SellerProfile sellerProfile = shipment.getOrderDispute().getListingOrderItem().getSeller();

                        //String fallbackSellerName = sellerProfile.getUser().getFirstName() + " " + sellerProfile.getUser().getLastName();

                       ShipmentConfirmationStatus confirmationStatus = shipment.getShipmentConfirmationStatus()!=null?shipment.getShipmentConfirmationStatus():null;
                        return ShipmentResponse.builder()
                                .id(shipment.getId())
                                .orderNumber(shipment.getOrderDispute().getListingOrderItem().getListingOrder().getOrderNumber())
                                .deliveredAt(shipment.getDeliveredAt())
                                .deliveryAddress(shipment.getSellerReturnAddress())
                                .listingOrderId(shipment.getOrderDispute().getListingOrderItem().getId())
                                .seller("Private person")
                                .itemSize(shipment.getItemSize())
                                .confirmationStatus(confirmationStatus!=null?confirmationStatus.name():null)
                                .shippedAt(shipment.getShippedAt())
                                .trackingNumber(shipment.getTrackingNumber())
                                .status(shipment.getShipmentStatus())
                                .build();
                    });

            return ListPageShipment.builder()
                    .shipments(shipments.getContent())
                    .totalPages(shipments.getTotalPages())
                    .page(shipments.getNumber())
                    .totalElements(shipments.getTotalElements())
                    .pageSize(shipments.getSize())
                    .build();
        }
        return ListPageShipment.builder().build();
    }

    public ShipmentStatus shipmentStatus(ListingOrderItem listingOrderItem) {
        return sellerShipmentRepo.findByListingOrderItemId(listingOrderItem.getId()).map(SellerShipment::getShipmentStatus).orElse(null);
    }

    public SellerShipment shipment(ListingOrderItem listingOrderItem) {
        return sellerShipmentRepo.findByListingOrderItemId(listingOrderItem.getId()).orElse(null);
    }

    private ShipmentStatus getShippingStatus(String status) {
        String cleanStatus = status.trim().toUpperCase();
        return switch (cleanStatus) {
            case "AWAITING_SHIPMENT" -> ShipmentStatus.AWAITING_SHIPMENT;
            case "SHIPPED" -> ShipmentStatus.SHIPPED;
            case "DELIVERED" -> ShipmentStatus.DELIVERED;
            case "RETURNED" -> ShipmentStatus.RETURNED;
            case "REJECTED" -> ShipmentStatus.REJECTED;
            default -> throw new IllegalArgumentException(
                    "Unsupported shipping method: " +cleanStatus
            );
        };
    }

    private String getMessage(String code) {
        return messageSource.getMessage(
                code,
                null,
                LocaleContextHolder.getLocale()
        );
    }

    private void createShipmentStatusNotification(
            AppUser buyer,
            ListingOrder listingOrder,
            ListingOrderItem listingOrderItem,
            SellerShipment shipment,
            String token
    ) {
        String titleKey;
        String messageKey;

        switch (shipment.getShipmentStatus()) {
            case SHIPPED -> {
                titleKey = "push.order.shipped.title";
                messageKey = "push.order.shipped.message";
            }
            case DELIVERED -> {
                titleKey = "push.order.delivered.title";
                messageKey = "push.order.delivered.message";
            }
            case RETURNED -> {
                titleKey = "push.order.returned.title";
                messageKey = "push.order.returned.message";
            }
            case REJECTED -> {
                titleKey = "push.order.rejected.title";
                messageKey = "push.order.rejected.message";
            }
            case CANCELLED -> {
                titleKey = "push.order.cancelled.title";
                messageKey = "push.order.cancelled.message";
            }
            default -> {
                return;
            }
        }

        String targetUrl = shipment.getShipmentStatus() == ShipmentStatus.DELIVERED
                ? "/delivery/confirm-receipt?token=" + token
                : "/account/orders/" + listingOrder.getId() + "/details";

        Notification notification = Notification.builder()
                .userId(buyer.getId())
                .type(NotificationType.ORDER_STATUS_CHANGED)
                .referenceId(String.valueOf(listingOrderItem.getId()))
                .targetUrl(targetUrl)
                .titleKey(titleKey)
                .messageKey(messageKey)
                .build();

        notificationRepository.save(notification);

        eventPublisher.publishEvent(
                new NotificationPushEvent(
                        buyer.getId(),
                        NotificationType.ORDER_STATUS_CHANGED,
                        titleKey,
                        messageKey,
                        targetUrl
                )
        );
    }
    @Transactional
    public void updateShippingStatus(Jwt jwt, ShipmentRequest request) {

        if (jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.unauthorized")
            );
        }

        AppUser appUser = appUserDetailsService.getAppUserByUsername(jwt.getSubject());

        SellerShipment shipment = sellerShipmentRepo
                .findById(request.getShipmentId())
                .orElse(null);

        if (shipment == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.not_found")
            );
        }

        boolean isSeller = appUser.getId().equals(
                shipment.getSeller().getUser().getId()
        );

        boolean isAdmin = appUser.getUserRoles().stream()
                .anyMatch(role -> role.getRole().equals("ROLE_ADMIN"));

        if (!isSeller && !isAdmin) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    getMessage("api_errors.shipment.unauthorized")
            );
        }

        if (shipment.getSellerShipmentToken().getShipmentConfirmationStatus()
                != ShipmentConfirmationStatus.CONFIRMED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.seller.not_confirmed")
            );
        }

        // Prevent further updates to terminal shipment statuses.
        if (shipment.getShipmentStatus() == ShipmentStatus.CANCELLED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.status.cancelled")
            );
        }

        if (shipment.getShipmentStatus() == ShipmentStatus.DELIVERED
                || shipment.getShipmentStatus() == ShipmentStatus.RETURNED
                || shipment.getShipmentStatus() == ShipmentStatus.REJECTED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    getMessage("api_errors.shipment.already_delivered")
            );
        }

        Instant requestedActionDate = request.getCreatedAt() != null
                ? request.getCreatedAt()
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                : null;

        String status = request.getStatus();

        boolean isPersonalPickup = "personal_pickup"
                .equalsIgnoreCase(shipment.getShippingMethod());

        boolean isShipped = "SHIPPED".equalsIgnoreCase(status);
        boolean isDelivered = "DELIVERED".equalsIgnoreCase(status);
        boolean isReturned = "RETURNED".equalsIgnoreCase(status);
        boolean isRejected = "REJECTED".equalsIgnoreCase(status);
        boolean isCancelled = "CANCELLED".equalsIgnoreCase(status);

        if ((isShipped || isDelivered) && requestedActionDate == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.missing_date")
            );
        }

        if (!isPersonalPickup
                && !isCancelled
                && request.getTrackingNumber() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.missing_tracking")
            );
        }

        if (isShipped) {
            Instant earliestAllowedDate = shipment.getCreatedAt()
                    .minus(1, ChronoUnit.DAYS);

            if (requestedActionDate.isBefore(earliestAllowedDate)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_responses.shipment.shipment.date.error")
                );
            }

            shipment.setShippedAt(requestedActionDate);

        } else if (isDelivered) {

            if (!isPersonalPickup) {
                Instant existingShippedAt = shipment.getShippedAt();

                if (existingShippedAt == null) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            getMessage("api_errors.shipment.validation.not_shipped_yet")
                    );
                }

                if (requestedActionDate.isBefore(existingShippedAt)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            getMessage("api_errors.shipment.validation.invalid_delivery_sequence")
                    );
                }
            }

            // Personal pickup does not have a shippedAt stage.
            shipment.setDeliveredAt(requestedActionDate);

        } else if (isReturned) {
            shipment.setDeliveredAt(
                    requestedActionDate != null
                            ? requestedActionDate
                            : Instant.now()
            );
        }

        if (isRejected) {
            shipment.setShipmentStatus(getShippingStatus(status));
            shipment.setComment(request.getComment());
            shipment.setDeliveredAt(requestedActionDate);

            SellerShipment sellerShipment = sellerShipmentRepo.save(shipment);

            ListingOrderItem listingOrderItem = sellerShipment.getListingOrderItem();
            ListingOrder listingOrder = listingOrderItem.getListingOrder();

            AppUser buyer = appUserDetailsService.getAppUserId(
                    listingOrder.getBuyer().getId()
            );

            createShipmentStatusNotification(
                    buyer,
                    listingOrder,
                    listingOrderItem,
                    sellerShipment,
                    null
            );

            String buyerName = buyer.getFirstName() + " " + buyer.getLastName();

            String product = listingOrderItem.getInventoryItem()
                    .getProductCatalog()
                    .getName();

            emailNotificationService.sendRejectionStatusToBuyer(
                    buyer.getUsername(),
                    buyerName,
                    listingOrder.getOrderNumber(),
                    product
            );

            return;
        }

        shipment.setShipmentStatus(getShippingStatus(status));
        shipment.setComment(request.getComment());

        if (!isCancelled) {
            shipment.setTrackingNumber(request.getTrackingNumber());
        }

        SellerShipment sellerShipment = sellerShipmentRepo.save(shipment);

        ListingOrderItem listingOrderItem = sellerShipment.getListingOrderItem();

        String token = "";

        if (isDelivered) {
            token = UtilService.generateReceiptConfirmationToken();

            listingOrderItem.setReceiptConfirmationToken(token);
            listingOrderItem.setReceiptConfirmationTokenExpiresAt(
                    Instant.now().plus(3, ChronoUnit.DAYS)
            );
            listingOrderItem.setReceiptConfirmedAt(null);

            listingOrderService.save(listingOrderItem);
        }

        ListingOrder listingOrder = listingOrderItem.getListingOrder();

        AppUser buyer = appUserDetailsService.getAppUserId(
                listingOrder.getBuyer().getId()
        );

        createShipmentStatusNotification(
                buyer,
                listingOrder,
                listingOrderItem,
                sellerShipment,
                token
        );

        String buyerName = buyer.getFirstName() + " " + buyer.getLastName();

        String product = listingOrderItem.getInventoryItem()
                .getProductCatalog()
                .getName();

        emailNotificationService.sendShipmentStatusToBuyer(
                buyer.getUsername(),
                buyerName,
                listingOrder.getOrderNumber(),
                product,
                sellerShipment.getShipmentStatus().name(),
                sellerShipment.getTrackingNumber(),
                sellerShipment.getShippingMethod(),
                token
        );
    }

    /**
     * AUTOMATED RETURN COURIER WEBHOOK RECEIVER
     * Updates real-time parcel tracks on your Railway persistent volume data records.
     * Automatically triggers the final platform ledger clawbacks when the item lands back with the seller.
     */

    @Transactional
    public ResponseDto<Boolean> updateReturnShippingStatus(
            Jwt jwt,
            ShipmentRequest request
    ) {
        if (jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    getMessage("api_errors.shipment.unauthorized")
            );
        }

        ReturnShipment shipment = returnShipmentRepo.findById(request.getShipmentId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        getMessage("api_errors.shipment.not_found")
                ));

        if (shipment.getShipmentStatus() == ShipmentStatus.DELIVERED
                || shipment.getShipmentStatus() == ShipmentStatus.RETURNED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.already_delivered")
            );
        }

        String status = request.getStatus();

        boolean isShipped = "SHIPPED".equalsIgnoreCase(status);
        boolean isDelivered = "DELIVERED".equalsIgnoreCase(status);
        boolean isReturned = "RETURNED".equalsIgnoreCase(status);

        if (!isShipped && !isDelivered && !isReturned) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_status")
            );
        }

        Instant requestedActionDate = request.getCreatedAt() != null
                ? request.getCreatedAt()
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                : null;

        if (requestedActionDate == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.missing_date")
            );
        }

        if (isShipped) {
            shipment.setShippedAt(requestedActionDate);
            shipment.setTrackingNumber(request.getTrackingNumber());

        } else {
            Instant existingShippedAt = shipment.getShippedAt();

            if (existingShippedAt == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.validation.not_shipped_yet")
                );
            }

            if (requestedActionDate.isBefore(existingShippedAt)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.validation.invalid_delivery_sequence")
                );
            }

            shipment.setDeliveredAt(requestedActionDate);
        }

        shipment.setShipmentStatus(getShippingStatus(status));

        // Generate confirmation token for DELIVERED or RETURNED.
        boolean requiresConfirmation = isDelivered || isReturned;
        String token = null;

        if (requiresConfirmation) {
            token = UtilService.generateShipmentToken().getToken();

            shipment.setReceiptConfirmationToken(token);
            shipment.setReceiptConfirmationTokenExpiresAt(
                    Instant.now().plus(2, ChronoUnit.DAYS)
            );
        }

        ReturnShipment updatedShipment = returnShipmentRepo.saveAndFlush(shipment);

        // Notify recipient about every return-shipment status update.
        sendNotification(updatedShipment, token);

        return ResponseDto.<Boolean>builder()
                .data(true)
                .message(getMessage("api_responses.shipment.updated_success"))
                .httpStatus(HttpStatus.OK.value())
                .build();
    }




    private void sendNotification(ReturnShipment shipment, String token) {
        if (shipment == null) return;

        // STEP 1: DEFENSIVE EXTRACTION LAYER
        OrderDispute returnOrder = shipment.getOrderDispute();
        if (returnOrder == null) {
            log.error("Notification Shield: Aborting dispatch. OrderReturn relation missing for Shipment ID: {}", shipment.getId());
            return;
        }

        ListingOrderItem listingOrderItem = returnOrder.getListingOrderItem();
        if (listingOrderItem == null) {
            log.error("Notification Shield: Aborting dispatch. ListingOrderItem snapshot missing for Return ID: {}", returnOrder.getId());
            return;
        }

        ListingOrder order = listingOrderItem.getListingOrder();
        SellerProfile sellerProfile = listingOrderItem.getSeller();

        // STEP 2:  EXTRACT CORRECT ADDRESS CHANNELS
        // Seller details (Receiving the returned box)
        String sellerEmail = (sellerProfile != null && sellerProfile.getUser() != null) ? sellerProfile.getUser().getUsername() : null;
        String sellerName = sellerProfile != null ? sellerProfile.getFullLegalName() : "Użytkownik Kasoa";


        String orderNumber = order != null ? order.getOrderNumber() : "000000";
        String productName = listingOrderItem.getProductNameSnapshot() != null ? listingOrderItem.getProductNameSnapshot() : "Produkt";

        // Pull dynamically from your enum mapping fields instead of hardcoding "DPD"!
        String activeCarrierMethod = shipment.getCarrier() != null ? shipment.getCarrier() : "PRZESYŁKA_MANUALNA";
        String trackingCodeStr = shipment.getTrackingNumber() != null ? shipment.getTrackingNumber() : "BRAK_NUMERU";
        String currentStatusStr = shipment.getShipmentStatus() != null ? shipment.getShipmentStatus().name() : "PENDING";

        log.info("Notification Shield: Preparing dual dispatch routes for Return Tracking Ref: #{}", trackingCodeStr);

        //  STEP 3: DISPATCH EMAIL METRICS TO THE CORRECT CHANNELS

        // Route A: Alert the Seller that their manual confirmation link token is ready for inspection
        if (sellerEmail != null && token != null) {
            log.info("Notification Shield: Routing signed manual verification token link to Seller: {}", sellerEmail);

            // Reuses your async Resend service engine to push your new polymorphic link url tracking parameters
            emailNotificationService.sendShipmentStatusToSeller(
                    sellerEmail,
                    sellerName,
                    orderNumber,
                    productName,
                    currentStatusStr,
                    trackingCodeStr,
                    activeCarrierMethod,
                    token
            );
        }

    }


    /**
     * Confirms the shipment delivery and triggers the associated financial refund to buyer.
     * Enforced with a database transaction to prevent race conditions.
     */
    @Transactional
    public Boolean validateAndProcessDelivery(String token) {

        if (token == null || token.isBlank()) {
            return false;
        }

        // 1. Fetch shipment with a pessimistic write lock.
        ReturnShipment shipment = returnShipmentRepo
                .findByReceiptConfirmationTokenForUpdate(token)
                .orElse(null);

        if (shipment == null) {
            return false;
        }

        Instant now = Instant.now();

        // 2. Verify token expiration.
        Instant expiresAt = shipment.getReceiptConfirmationTokenExpiresAt();

        if (expiresAt == null || !expiresAt.isAfter(now)) {
            return false;
        }

        // 3. Prevent duplicate confirmation.
        if (shipment.getReceiptConfirmedAt() != null
                || shipment.getShipmentConfirmationStatus()
                == ShipmentConfirmationStatus.CONFIRMED) {
            return false;
        }

        // 4. Confirm delivery.
        shipment.setReceiptConfirmedAt(now);
        shipment.setShipmentConfirmationStatus(
                ShipmentConfirmationStatus.CONFIRMED
        );

        // 5. Invalidate token immediately.
        shipment.setReceiptConfirmationTokenExpiresAt(now);
        shipment.setReceiptConfirmationToken(null);

        // 6. Persist confirmation.
       ReturnShipment returnShipment = returnShipmentRepo.save(shipment);

        log.info(
                "Return shipment receipt confirmed successfully. Shipment ID: {}",
                shipment.getId()
        );

        //cancel order for refund
        ListingOrderItem orderItem = returnShipment.getOrderDispute().getListingOrderItem();
        listingOrderService.executeBuyerReturnItemRefund(orderItem);

        return true;
    }

    /**
     * check that item return is not already confirmed when seller reuses the link
     * @param token
     * @return
     */
    @Transactional
    public boolean isItemReturnConfirmed(String token) {

     ReturnShipment orderItem=  returnShipmentRepo.findByReceiptConfirmationToken(token).orElse(null);

        if (orderItem == null) {
            return false;
        }
        // Already confirmed
        return orderItem.getShipmentConfirmationStatus()==ShipmentConfirmationStatus.CONFIRMED || orderItem.getReceiptConfirmedAt()!=null;
    }

    @Transactional(readOnly = true)
    private ListPageShipment allShipments(
            Jwt jwt,
            Integer page,
            Integer size,
            String query
    ) {
        if (jwt != null) {
            Pageable pageable = PageRequest.of(
                    page == 0 ? page : page - 1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Specification<SellerShipment> specification = Specification
                    .where(SellerShipmentSpecs.matchQuery(query));

            Page<ShipmentResponse> shipments = sellerShipmentRepo
                    .findAll(specification,pageable)
                    .map(shipment -> {

                        String confirmation = shipment.getSellerShipmentToken().getShipmentConfirmationStatus()!=null?
                                shipment.getSellerShipmentToken().getShipmentConfirmationStatus().name():null;

                         return    ShipmentResponse.builder()
                                        .id(shipment.getId())
                                        .deliveredAt(shipment.getDeliveredAt())
                                        .deliveryAddress(shipment.getShippingAddress())
                                        .listingOrderId(
                                                shipment.getListingOrderItem().getListingId()
                                        )
                                        .seller(
                                                shipment.getSeller().getUser().getFirstName()
                                                        + " "
                                                        + shipment.getSeller().getUser().getLastName()
                                        )
                                 .shippingCostPayer(shipment.getListingOrderItem().getShippingCostPayer())
                                        .shippedAt(shipment.getShippedAt())
                                        .itemSize(shipment.getItemSize().name())
                                        .trackingNumber(shipment.getTrackingNumber())
                                        .status(shipment.getShipmentStatus())
                                 .confirmationStatus(confirmation)
                                 .shippingMethod(shipment.getShippingMethod())
                                        .orderNumber(
                                                shipment.getListingOrderItem()
                                                        .getListingOrder()
                                                        .getOrderNumber()
                                        )
                                        .build();
                            }

                            );

            return ListPageShipment.builder()
                    .shipments(shipments.getContent())
                    .totalPages(shipments.getTotalPages())
                    .page(shipments.getNumber())
                    .totalElements(shipments.getTotalElements())
                    .pageSize(shipments.getSize())
                    .build();
        }

        return ListPageShipment.builder().build();
    }

    @Transactional(readOnly = true)
    private ListPageShipment allReturnShipments(
            Jwt jwt,
            Integer page,
            Integer size
    ) {
        if (jwt != null) {
            Pageable pageable = PageRequest.of(
                    page == 0 ? page : page - 1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Page<ShipmentResponse> shipments = returnShipmentRepo
                    .findAll(pageable)
                    .map(shipment -> {
                        SellerProfile seller = shipment
                                .getOrderDispute()
                                .getListingOrderItem()
                                .getSeller();

                        String sellerName = seller.getUser().getFirstName()
                                + " "
                                + seller.getUser().getLastName();

                        return ShipmentResponse.builder()
                                .id(shipment.getId())
                                .deliveredAt(shipment.getDeliveredAt())
                                .deliveryAddress(shipment.getSellerReturnAddress())
                                .listingOrderId(
                                        shipment.getOrderDispute()
                                                .getListingOrderItem()
                                                .getListingId()
                                )
                                .seller(sellerName)
                                .shippedAt(shipment.getShippedAt())
                                .trackingNumber(shipment.getTrackingNumber())
                                .status(shipment.getShipmentStatus())
                                .confirmationStatus(shipment.getShipmentConfirmationStatus().name())
                                .itemSize(shipment.getItemSize())
                                .orderNumber(
                                        shipment.getOrderDispute()
                                                .getListingOrderItem()
                                                .getListingOrder()
                                                .getOrderNumber()
                                )
                                .build();
                    });

            return ListPageShipment.builder()
                    .shipments(shipments.getContent())
                    .totalPages(shipments.getTotalPages())
                    .page(shipments.getNumber())
                    .totalElements(shipments.getTotalElements())
                    .pageSize(shipments.getSize())
                    .build();
        }

        return ListPageShipment.builder().build();
    }


    @Transactional(readOnly = true)
    public ListPageShipment actualShipments(
            Jwt jwt,
            Integer page,
            Integer size,
            String query
    ) {
        if (jwt != null) {
            List<String> authorities =
                    jwt.getClaimAsStringList("authorities");

            if (authorities == null) {
                authorities = jwt.getClaimAsStringList("ROLE");
            }

            boolean isAdmin = authorities != null
                    && authorities.contains("ROLE_ADMIN");

            if (isAdmin) {
                return allShipments(jwt, page, size,query);
            }

            return sellerShipments(jwt, query,page, size);
        }

        return ListPageShipment.builder().build();
    }

    @Transactional(readOnly = true)
    public ListPageShipment returnShipments(
            Jwt jwt,
            Integer page,
            Integer size
    ) {
        if (jwt != null) {
            List<String> authorities =
                    jwt.getClaimAsStringList("authorities");

            if (authorities == null) {
                authorities = jwt.getClaimAsStringList("ROLE");
            }

            boolean isAdmin = authorities != null
                    && authorities.contains("ROLE_ADMIN");

            if (isAdmin) {
                return allReturnShipments(jwt, page, size);
            }

            return buyerShipments(jwt, page, size);
        }

        return ListPageShipment.builder().build();
    }

    @Transactional(readOnly = true)
    public Long myShipments(Jwt jwt) {
        if (jwt != null) {
            AppUser appUser =
                    appUserDetailsService.getAppUserByUsername(jwt.getSubject());

            SellerProfile seller =
                    sellerProfileService.getSellerProfile(appUser.getId());

            return sellerShipmentRepo.findBySeller(seller)
                    .stream()
                    .map(SellerShipment::getShipmentStatus)
                    .filter(status -> status == ShipmentStatus.AWAITING_SHIPMENT)
                    .count();
        }

        return 0L;
    }

    @Transactional(readOnly = true)
    public SellerShipment recentShipment(Jwt jwt) {
        if (jwt != null) {
            AppUser appUser =
                    appUserDetailsService.getAppUserByUsername(jwt.getSubject());

            SellerProfile seller =
                    sellerProfileService.getSellerProfile(appUser.getId());

            if (seller != null) {
                return sellerShipmentRepo
                        .findFirstBySellerIdOrderByCreatedAtDesc(seller.getId())
                        .orElse(null);
            }
        }

        return null;
    }

    public ShipmentStatus getShipmentStatus(String orderNumber) {
        return sellerShipmentRepo
                .findByListingOrderItemListingOrderOrderNumber(orderNumber)
                .map(SellerShipment::getShipmentStatus)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public ResponseDto<Object> getShipment(String token) {

        SellerShipmentToken shipmentToken = sellerShipmentTokenRepo
                .findByToken(token)
                .orElse(null);

        if (shipmentToken == null) {
            return ResponseDto.builder()
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .data(null)
                    .message("Record does not exist")
                    .build();
        }

        List<ShipmentItemResponse> allItems = sellerShipmentRepo
                .findBySellerShipmentTokenToken(token)
                .stream()
                .filter(shipment -> shipment.getListingOrderItem() != null)
                .map(shipment -> {
                    ListingOrderItem orderItem = shipment.getListingOrderItem();

                    return ShipmentItemResponse.builder()
                            .shipmentId(shipment.getId())
                            .shipmentMethod(shipment.getShippingMethod())
                            .productName(orderItem.getProductNameSnapshot())
                            .shippingCostPayer(orderItem.getShippingCostPayer())
                            .orderNumber(orderItem.getListingOrder().getOrderNumber())
                            .build();
                })
                .toList();

        List<ShipmentItemResponse> activeItems = allItems.stream()
                .filter(item -> {
                    return sellerShipmentRepo
                            .findById(item.getShipmentId())
                            .map(shipment -> shipment.getListingOrderItem()
                                    .getOrderItemStatus() != OrderItemStatus.CANCELLED)
                            .orElse(false);
                })
                .toList();

        boolean alreadyConfirmed =
                shipmentToken.getShipmentConfirmationStatus()
                        == ShipmentConfirmationStatus.CONFIRMED;

        String message;

        if (allItems.isEmpty()) {
            message = messageSource.getMessage("api_errors.shipment.validation.none_selected",null,LocaleContextHolder.getLocale());
        } else if (activeItems.isEmpty()) {
            message = messageSource.getMessage(           "api_errors.shipment.cancelled",null,LocaleContextHolder.getLocale());

        } else if (alreadyConfirmed) {
            message =  messageSource.getMessage(           "api.errors.shipment.already-confirmed",null,LocaleContextHolder.getLocale());

        } else {
            message = null;
        }

        return ResponseDto.builder()
                .httpStatus(HttpStatus.OK.value())
                .data(activeItems)
                .message(message)
                .build();
    }

    @Transactional(readOnly = true)
    public List<SellerShipment> getSellerShipments(String token){
        return   sellerShipmentRepo.findBySellerShipmentTokenToken(token);
    }



    @Transactional(readOnly = true)
    public SellerShipment getShipments(Long orderItemId){
        return   sellerShipmentRepo.findByListingOrderItemId(orderItemId).orElse(null);
    }


    @Transactional
    public boolean updateAndOrderCourierConfirmation(
            ShipmentConfirmationRequest request
    ) {

        // 1. Validate request and token
        if (request == null
                || !StringUtils.hasText(request.getToken())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.missing_info")
            );
        }

        String token = request.getToken();
        Instant now = Instant.now();

        // 2. Validate and lock token
        SellerShipmentToken sellerShipmentToken =
                sellerShipmentTokenRepo.findByTokenForUpdate(token)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                getMessage("api_errors.shipment.invalid_token")
                        ));

        if (sellerShipmentToken.getExpiresAt() == null
                || !sellerShipmentToken.getExpiresAt().isAfter(now)
                || sellerShipmentToken.getUsedAt() != null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.token_expired_or_used")
            );
        }

        // 3. Retrieve all shipments associated with the token
        List<SellerShipment> itemsToShip =
                sellerShipmentRepo.findBySellerShipmentTokenToken(token);

        // Empty selection means all products are unavailable.
        // Missing shipmentIds must not accidentally cancel all orders.
        if (request.getShipmentIds() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.missing_info")
            );
        }

        Set<Long> requestedIds =
                new HashSet<>(request.getShipmentIds());

        Set<Long> allowedIds = itemsToShip.stream()
                .map(SellerShipment::getId)
                .collect(Collectors.toSet());

        // Prevent confirmation of shipments belonging to another token
        if (!allowedIds.containsAll(requestedIds)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.invalid_items")
            );
        }

        // 4. Separate confirmed and unconfirmed shipments
        List<SellerShipment> confirmedShipments =
                itemsToShip.stream()
                        .filter(item ->
                                requestedIds.contains(item.getId()))
                        .toList();

        List<SellerShipment> itemsToCancel =
                itemsToShip.stream()
                        .filter(item ->
                                !requestedIds.contains(item.getId()))
                        .toList();

        // 5. Determine whether a pickup address is required
        boolean requiresPickupAddress =
                confirmedShipments.stream().anyMatch(item ->
                        !item.getListingOrderItem().getShippingCostPayer().equalsIgnoreCase(
                                                       ShippingCostPayer.SELLER.name())
                                || "personal_pickup".equalsIgnoreCase(
                                item.getShippingMethod()
                        )
                );

        var pickup = request.getPickupAddress();

        String sellerAddress = null;

        // Validate pickup address only when required
        if (requiresPickupAddress) {

            if (pickup == null
                    || !StringUtils.hasText(request.getName())
                    || !StringUtils.hasText(pickup.getStreet())
                    || !StringUtils.hasText(pickup.getPostalCode())
                    || !StringUtils.hasText(pickup.getCity())
                    || !StringUtils.hasText(pickup.getCountry())
                    || !StringUtils.hasText(pickup.getContact())) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.missing_info")
                );
            }

            sellerAddress = String.join(
                    ", ",
                    request.getName().trim(),
                    pickup.getStreet().trim(),
                    pickup.getPostalCode().trim(),
                    pickup.getCity().trim(),
                    pickup.getCountry().trim()
            );
        }

        // 6. Confirm token usage
        sellerShipmentToken.setUsedAt(now);

        sellerShipmentToken.setShipmentConfirmationStatus(
                ShipmentConfirmationStatus.CONFIRMED
        );

        sellerShipmentTokenRepo.save(sellerShipmentToken);

        // 7. Process confirmed shipments
        for (SellerShipment itemToShip : confirmedShipments) {

            boolean sellerPaid =
                    itemToShip.getListingOrderItem().getShippingCostPayer().equalsIgnoreCase(
                            ShippingCostPayer.SELLER.name());

            boolean personalPickup =
                    "personal_pickup".equalsIgnoreCase(
                            itemToShip.getShippingMethod()
                    );

            itemToShip.setSellerComment(request.getComment());

            // Seller arranges and pays for shipping.
            // No pickup address is required.
            if (sellerPaid && !personalPickup) {

                sellerShipmentRepo.save(itemToShip);

                var orderItem = itemToShip.getListingOrderItem();
                var order = orderItem.getListingOrder();

                emailNotificationService
                        .sendSellerManagedShipmentInstructions(
                                orderItem.getSeller().getUser().getUsername(),
                                orderItem.getSellerNameSnapshot(),
                                order.getOrderNumber(),
                                orderItem.getProductNameSnapshot(),
                                order.getBuyerNameSnapshot(),
                                order.getShippingAddress()
                        );

                continue;
            }

            // Buyer-paid shipping or personal collection
            itemToShip.setCollectionAddress(sellerAddress);

            SellerShipment updateData =
                    sellerShipmentRepo.save(itemToShip);

            // Personal collection notifications
            if (personalPickup) {

                var orderItem = itemToShip.getListingOrderItem();
                var order = orderItem.getListingOrder();

                String product =
                        orderItem.getProductNameSnapshot();

                String email =
                        order.getBuyer().getUsername();

                String name =
                        order.getBuyerNameSnapshot();

                String orderNumber =
                        order.getOrderNumber();

                // Notify buyer about personal collection
                emailNotificationService
                        .sendCollectionNotificationToBuyer(
                                email,
                                name,
                                orderNumber,
                                product,
                                updateData.getCollectionAddress(),
                                pickup.getContact(),
                                updateData.getSellerComment()
                        );

                // Notify seller about personal collection
                String sellerEmail =
                        orderItem.getSeller()
                                .getUser()
                                .getUsername();

                String sellerName =
                        orderItem.getSellerNameSnapshot();

                emailNotificationService
                        .sendPersonalCollectionDeliveryInstructionToSeller(
                                sellerEmail,
                                sellerName,
                                orderNumber,
                                product
                        );
            }
        }

        // 8. Cancel unconfirmed shipments
        for (SellerShipment unconfirmedItem : itemsToCancel) {

            unconfirmedItem.setShipmentStatus(
                    ShipmentStatus.CANCELLED
            );

            sellerShipmentRepo.save(unconfirmedItem);
        }

        // 9. Cancel corresponding order items
        itemsToCancel.stream()
                .map(SellerShipment::getListingOrderItem)
                .forEach(
                        listingOrderService::cancelUnconfirmedShipment
                );

        return true;
    }


}
