package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.*;
import com.pages.enums.*;
import com.pages.exception.InvalidOperationException;
import com.pages.model.*;
import com.pages.repository.ReturnShipmentRepo;
import com.pages.repository.SellerShipmentRepo;
import com.pages.repository.SellerShipmentTokenRepo;
import com.pages.specs.SellerShipmentSpecs;
import com.pages.util.UtilService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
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
    private final BusinessAuditService businessAuditService;

    @PersistenceContext
    private EntityManager entityManager;
    private final PasswordEncoder passwordEncoder;
    private static final int COLLECTION_CODE_EXPIRY_DAYS = 7;
    private final SecureRandom secureRandom = new SecureRandom();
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
                                    .shippingCostPayer(shipment.getListingOrderItem().getShippingCostPayer())
                                    .collectionAddress(shipment.getCollectionAddress())

                                    .shippingMethod(shipment.getShippingMethod())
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

    private PersonalCollectionCodeResult generatePersonalCollectionCode(
            SellerShipment shipment
    ) {

        String code = String.format(
                "%06d",
                secureRandom.nextInt(1_000_000)
        );

        Instant expiresAt = Instant.now().plus(7, ChronoUnit.DAYS);

        shipment.setCollectionCodeHash(
                passwordEncoder.encode(code)
        );

        shipment.setCollectionCodeExpiresAt(expiresAt);
        shipment.setCollectionCodeAttempts(0);
        shipment.setCollectionCodeUsed(false);
        shipment.setCollectionConfirmedAt(null);

        SellerShipment savedShipment =
                sellerShipmentRepo.saveAndFlush(shipment);

        return new PersonalCollectionCodeResult(savedShipment, code);
    }




    @Transactional
    public ResponseDto updateShippingStatus(Jwt jwt, ShipmentRequest request) {

        if (jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.unauthorized")
            );
        }

        if (request == null || request.getShipmentId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.not_found")
            );
        }

        AppUser appUser = appUserDetailsService.getAppUserByUsername(
                jwt.getSubject()
        );

        SellerShipment shipment = sellerShipmentRepo
                .findByIdForUpdate(request.getShipmentId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.not_found")
                ));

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

        if (shipment.getSellerShipmentToken() == null
                || shipment.getSellerShipmentToken()
                .getShipmentConfirmationStatus()
                != ShipmentConfirmationStatus.CONFIRMED) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.seller.not_confirmed")
            );
        }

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

        // Capture the original status before making any changes.
        String previousStatus = shipment.getShipmentStatus().name();

        Instant requestedActionDate = request.getCreatedAt() != null
                ? request.getCreatedAt()
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                : null;

        String status = request.getStatus();

        if (status == null || status.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_status")
            );
        }

        boolean isPersonalPickup = "personal_pickup"
                .equalsIgnoreCase(shipment.getShippingMethod());

        boolean isShipped = "SHIPPED".equalsIgnoreCase(status);
        boolean isDelivered = "DELIVERED".equalsIgnoreCase(status);
        boolean isReturned = "RETURNED".equalsIgnoreCase(status);
        boolean isRejected = "REJECTED".equalsIgnoreCase(status);

        if (isReturned) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.status.return_not_permitted")
            );
        }

        if (!isShipped && !isDelivered && !isRejected) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_status")
            );
        }

        if (!isPersonalPickup
                && (request.getTrackingNumber() == null
                || request.getTrackingNumber().isBlank())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.missing_tracking")
            );
        }

        // =====================================================
        // SHIPPED
        // =====================================================

        if (isShipped) {

            Instant earliestAllowedDate = shipment.getCreatedAt()
                    .minus(1, ChronoUnit.DAYS);

            if (requestedActionDate == null
                    || requestedActionDate.isBefore(earliestAllowedDate)) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_responses.shipment.shipment.date.error")
                );
            }

            shipment.setShippedAt(requestedActionDate);
        }

        // =====================================================
        // DELIVERED - PERSONAL COLLECTION
        // =====================================================

        else if (isDelivered && isPersonalPickup) {

            ResponseDto verification = verifyPersonalCollectionCode(
                    shipment,
                    request.getCode()
            );

            if (!Boolean.TRUE.equals(verification.getData())) {
                return verification;
            }

            Instant confirmedAt = Instant.now();

            shipment.setCollectionCodeUsed(true);
            shipment.setCollectionConfirmedAt(confirmedAt);
            shipment.setCollectionCodeHash(null);
            shipment.setCollectionCodeExpiresAt(null);

            shipment.setDeliveredAt(confirmedAt);
            shipment.setShipmentStatus(ShipmentStatus.DELIVERED);
            shipment.setComment(request.getComment());

            SellerShipment savedShipment =
                    sellerShipmentRepo.save(shipment);

            ListingOrderItem listingOrderItem =
                    savedShipment.getListingOrderItem();

            listingOrderItem.setReceiptConfirmationStatus(
                    ReceiptConfirmationStatus.PENDING
            );

            listingOrderItem.setReceiptConfirmationToken(null);

            listingOrderItem.setReceiptConfirmationTokenExpiresAt(
                    confirmedAt.plus(24, ChronoUnit.HOURS)
            );

            listingOrderItem.setReceiptConfirmedAt(null);

            listingOrderService.save(listingOrderItem);

            ListingOrder listingOrder =
                    listingOrderItem.getListingOrder();

            // Record the successfully verified collection.
            businessAuditService.record(
                    new AuditEventCommand(
                            AuditAggregateType.SHIPMENT.name(),
                            savedShipment.getId().toString(),
                            AuditEventType.COLLECTION_CONFIRMED.name(),
                            previousStatus,
                            ShipmentStatus.DELIVERED.name(),
                            AuditSource.API,
                            "Personal collection confirmed after successful collection code verification.",
                            new AuditMetadata(
                                    listingOrder.getOrderNumber(),
                                    "Personal collection successfully verified.",
                                    Map.of(
                                            "collectionConfirmedAt", confirmedAt.toString(),
                                            "receiptConfirmationStatus", "PENDING"
                                    )
                            ),
                            listingOrder.getOrderNumber(),
                            null,
                            null
                    )
            );

            AppUser buyer = appUserDetailsService.getAppUserId(
                    listingOrder.getBuyer().getId()
            );

            String buyerName = buyer.getFirstName() + " "
                    + buyer.getLastName();

            String product = listingOrderItem.getProductNameSnapshot();

            emailNotificationService.sendPersonalCollectionConfirmedToBuyer(
                    buyer.getUsername(),
                    buyerName,
                    listingOrder.getOrderNumber(),
                    product,
                    confirmedAt
            );

            return ResponseDto.builder()
                    .data(true)
                    .httpStatus(HttpStatus.OK.value())
                    .build();
        }

        // =====================================================
        // DELIVERED - COURIER
        // =====================================================

        else if (isDelivered) {

            Instant existingShippedAt = shipment.getShippedAt();

            if (existingShippedAt == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.validation.not_shipped_yet")
                );
            }

            if (requestedActionDate == null
                    || requestedActionDate.isBefore(existingShippedAt)) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.validation.invalid_delivery_sequence")
                );
            }

            shipment.setDeliveredAt(requestedActionDate);
        }

        // =====================================================
        // REJECTED - PERSONAL COLLECTION ONLY
        // =====================================================

        if (isRejected) {

            Instant rejectedAt = Instant.now();

            shipment.setCollectionCodeHash(null);
            shipment.setCollectionCodeExpiresAt(null);

            shipment.setShipmentStatus(ShipmentStatus.REJECTED);
            shipment.setComment(request.getComment());
            shipment.setDeliveredAt(null);

            SellerShipment savedShipment =
                    sellerShipmentRepo.save(shipment);

            ListingOrderItem listingOrderItem =
                    savedShipment.getListingOrderItem();

            listingOrderItem.setReceiptConfirmationStatus(
                    ReceiptConfirmationStatus.PENDING
            );

            listingOrderItem.setReceiptConfirmationToken(null);

            listingOrderItem.setReceiptConfirmationTokenExpiresAt(
                    rejectedAt.plus(24, ChronoUnit.HOURS)
            );

            listingOrderItem.setReceiptConfirmedAt(null);

            listingOrderService.save(listingOrderItem);

            ListingOrder listingOrder =
                    listingOrderItem.getListingOrder();

            // Record rejection in the shipment history.
            businessAuditService.record(
                    new AuditEventCommand(
                            AuditAggregateType.SHIPMENT.name(),
                            savedShipment.getId().toString(),
                            AuditEventType.SHIPMENT_STATUS_CHANGED.name(),
                            previousStatus,
                            ShipmentStatus.REJECTED.name(),
                            AuditSource.API,
                            "Personal collection was rejected.",
                            new AuditMetadata(
                                    listingOrder.getOrderNumber(),
                                    request.getComment(),
                                    Map.of(
                                            "rejectedAt", rejectedAt.toString(),
                                            "shippingMethod", shipment.getShippingMethod()
                                    )
                            ),
                            listingOrder.getOrderNumber(),
                            null,
                            null
                    )
            );

            AppUser buyer = appUserDetailsService.getAppUserId(
                    listingOrder.getBuyer().getId()
            );

            String buyerName = buyer.getFirstName() + " "
                    + buyer.getLastName();

            String product = listingOrderItem.getProductNameSnapshot();

            emailNotificationService.sendRejectionStatusToBuyer(
                    buyer.getUsername(),
                    buyerName,
                    listingOrder.getOrderNumber(),
                    product
            );

            return ResponseDto.builder()
                    .data(true)
                    .httpStatus(HttpStatus.OK.value())
                    .build();
        }

        // =====================================================
        // SAVE ORIGINAL SHIPMENT
        // =====================================================

        shipment.setShipmentStatus(getShippingStatus(status));
        shipment.setComment(request.getComment());
        shipment.setTrackingNumber(request.getTrackingNumber());

        SellerShipment sellerShipment =
                sellerShipmentRepo.save(shipment);

        ListingOrderItem listingOrderItem =
                sellerShipment.getListingOrderItem();

        String token = "";

        // =====================================================
        // COURIER RECEIPT CONFIRMATION
        // =====================================================

        if (isDelivered) {

            Instant deliveredConfirmationTime = Instant.now();

            token = UtilService.generateReceiptConfirmationToken();

            listingOrderItem.setReceiptConfirmationToken(token);

            listingOrderItem.setReceiptConfirmationTokenExpiresAt(
                    deliveredConfirmationTime.plus(24, ChronoUnit.HOURS)
            );

            listingOrderItem.setReceiptConfirmationStatus(
                    ReceiptConfirmationStatus.PENDING
            );

            listingOrderItem.setReceiptConfirmedAt(null);

            listingOrderService.save(listingOrderItem);
        }

        // =====================================================
        // RECORD SHIPMENT AUDIT EVENT
        // =====================================================

        ListingOrder listingOrder =
                listingOrderItem.getListingOrder();

        AuditEventType auditEventType;

        if (isShipped) {
            auditEventType = AuditEventType.SHIPMENT_DISPATCHED;
        } else if (isDelivered) {
            auditEventType = AuditEventType.SHIPMENT_DELIVERED;
        } else {
            auditEventType = AuditEventType.SHIPMENT_STATUS_CHANGED;
        }

        businessAuditService.record(
                new AuditEventCommand(
                        AuditAggregateType.SHIPMENT.name(),
                        sellerShipment.getId().toString(),
                        auditEventType.name(),
                        previousStatus,
                        sellerShipment.getShipmentStatus().name(),
                        AuditSource.API,
                        "Shipment status changed from "
                                + previousStatus
                                + " to "
                                + sellerShipment.getShipmentStatus().name()
                                + ".",
                        new AuditMetadata(
                                listingOrder.getOrderNumber(),
                                request.getComment(),
                                Map.of(
                                        "shippingMethod", sellerShipment.getShippingMethod(),
                                        "trackingNumber", sellerShipment.getTrackingNumber() == null
                                                ? ""
                                                : sellerShipment.getTrackingNumber()
                                )
                        ),
                        listingOrder.getOrderNumber(),
                        null,
                        null
                )
        );

        // =====================================================
        // NOTIFY BUYER
        // =====================================================

        AppUser buyer = appUserDetailsService.getAppUserId(
                listingOrder.getBuyer().getId()
        );

        String buyerName = buyer.getFirstName() + " "
                + buyer.getLastName();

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

        return ResponseDto.builder()
                .data(true)
                .httpStatus(HttpStatus.OK.value())
                .build();
    }






    private ResponseDto verifyPersonalCollectionCode(
            SellerShipment shipment,
            String submittedCode
    ) {
        if (submittedCode == null || submittedCode.isBlank()) {
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .message(getMessage("api_errors.collection.code_required"))
                    .build();
        }

        if (shipment == null) {
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .message(getMessage("api_errors.collection.code_invalid"))
                    .build();
        }

        if (shipment.isCollectionCodeUsed()) {
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .message(getMessage("api_errors.collection.code_used"))
                    .build();
        }

        if (shipment.getCollectionCodeAttempts() >= 5) {
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.LOCKED.value())
                    .message(getMessage("api_errors.collection.code_locked"))
                    .build();
        }

        if (shipment.getCollectionCodeHash() == null
                || shipment.getCollectionCodeExpiresAt() == null) {
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .message(getMessage("api_errors.collection.code_invalid"))
                    .build();
        }

        if (!shipment.getCollectionCodeExpiresAt().isAfter(Instant.now())) {
            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .message(getMessage("api_errors.collection.code_expired"))
                    .build();
        }

        boolean validCode = submittedCode.matches("\\d{6}")
                && passwordEncoder.matches(
                submittedCode,
                shipment.getCollectionCodeHash()
        );

        // =====================================================
        // 1. SUCCESSFUL CODE VERIFICATION
        // =====================================================

        if (validCode) {

            businessAuditService.record(
                    new AuditEventCommand(
                            AuditAggregateType.SHIPMENT.name(),
                            shipment.getId().toString(),
                            AuditEventType.COLLECTION_CODE_VERIFIED.name(),
                            "NOT_VERIFIED",
                            "VERIFIED",
                            AuditSource.API,
                            "Personal collection code successfully verified.",
                            new AuditMetadata(
                                    null,
                                    null,
                                    Map.of(
                                            "verificationResult", "SUCCESS",
                                            "attempts", shipment.getCollectionCodeAttempts()
                                    )
                            ),
                            null,
                            null,
                            null
                    )
            );

            return ResponseDto.builder()
                    .data(true)
                    .httpStatus(HttpStatus.OK.value())
                    .build();
        }

        // =====================================================
        // 2. FAILED CODE VERIFICATION
        // =====================================================

        int previousAttempts = shipment.getCollectionCodeAttempts();
        int attempts = previousAttempts + 1;

        shipment.setCollectionCodeAttempts(attempts);

        SellerShipment savedShipment =
                sellerShipmentRepo.saveAndFlush(shipment);

        businessAuditService.record(
                new AuditEventCommand(
                        AuditAggregateType.SHIPMENT.name(),
                        savedShipment.getId().toString(),
                        AuditEventType.COLLECTION_CODE_FAILED.name(),
                        String.valueOf(previousAttempts),
                        String.valueOf(attempts),
                        AuditSource.API,
                        "Incorrect personal collection code submitted.",
                        new AuditMetadata(
                                null,
                                null,
                                Map.of(
                                        "attempts", attempts,
                                        "maximumAttempts", 5,
                                        "verificationResult", "FAILED"
                                )
                        ),
                        null,
                        null,
                        null
                )
        );

        log.info(
                "Personal collection code failed. Attempts: {}",
                attempts
        );

        // =====================================================
        // 3. GENERATE A REPLACEMENT AFTER FIVE FAILED ATTEMPTS
        // =====================================================

        if (attempts >= 5) {

            Instant previousExpiry =
                    savedShipment.getCollectionCodeExpiresAt();

            PersonalCollectionCodeResult result =
                    generatePersonalCollectionCode(savedShipment);

            SellerShipment updatedShipment = result.shipment();

            ListingOrderItem item =
                    updatedShipment.getListingOrderItem();

            ListingOrder order = item.getListingOrder();

            businessAuditService.record(
                    new AuditEventCommand(
                            AuditAggregateType.SHIPMENT.name(),
                            updatedShipment.getId().toString(),
                            AuditEventType.COLLECTION_CODE_REGENERATED.name(),
                            previousExpiry == null
                                    ? null
                                    : previousExpiry.toString(),
                            updatedShipment.getCollectionCodeExpiresAt() == null
                                    ? null
                                    : updatedShipment.getCollectionCodeExpiresAt().toString(),
                            AuditSource.API,
                            "A new personal collection code was generated after five failed verification attempts.",
                            new AuditMetadata(
                                    order.getOrderNumber(),
                                    "Maximum failed verification attempts reached.",
                                    Map.of(
                                            "failedAttempts", attempts,
                                            "reason", "MAXIMUM_FAILED_ATTEMPTS"
                                    )
                            ),
                            order.getOrderNumber(),
                            null,
                            null
                    )
            );

            emailNotificationService.sendPersonalCollectionCodeToBuyer(
                    order.getBuyer().getUsername(),
                    order.getBuyerNameSnapshot(),
                    order.getOrderNumber(),
                    item.getProductNameSnapshot(),
                    result.code(),
                    updatedShipment.getCollectionCodeExpiresAt()
            );

            return ResponseDto.builder()
                    .data(false)
                    .httpStatus(HttpStatus.CONFLICT.value())
                    .message(getMessage("api_errors.collection.new_code_sent"))
                    .build();
        }

        // =====================================================
        // 4. INVALID CODE RESPONSE
        // =====================================================

        return ResponseDto.builder()
                .data(false)
                .httpStatus(HttpStatus.BAD_REQUEST.value())
                .message(getMessage("api_errors.collection.code_invalid"))
                .build();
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

        if (request == null || request.getShipmentId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.not_found")
            );
        }

        ReturnShipment shipment = returnShipmentRepo.findById(request.getShipmentId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        getMessage("api_errors.shipment.not_found")
                ));

        OrderDispute dispute = shipment.getOrderDispute();

        if (dispute == null || dispute.getListingOrderItem() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.not_found")
            );
        }

        ListingOrderItem orderItem = dispute.getListingOrderItem();

        boolean isPersonalCollection = "personal_pickup".equalsIgnoreCase(
                orderItem.getShippingMethod()
        );

        String authenticatedUsername = jwt.getSubject();

        if (authenticatedUsername == null || authenticatedUsername.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    getMessage("api_errors.shipment.unauthorized")
            );
        }

        String buyerUsername = dispute.getUser() != null
                ? dispute.getUser().getUsername()
                : null;

        String sellerUsername = orderItem.getSeller() != null
                && orderItem.getSeller().getUser() != null
                ? orderItem.getSeller().getUser().getUsername()
                : null;

        boolean isBuyer = buyerUsername != null
                && buyerUsername.equalsIgnoreCase(authenticatedUsername);

        boolean isSeller = sellerUsername != null
                && sellerUsername.equalsIgnoreCase(authenticatedUsername);

        boolean isAdmin = jwt.getClaimAsStringList("ROLE") != null
                && jwt.getClaimAsStringList("ROLE").stream()
                .anyMatch(role ->
                        "ROLE_ADMIN".equalsIgnoreCase(role)
                                || "ADMIN".equalsIgnoreCase(role)
                );

        if (!isBuyer && !isSeller && !isAdmin) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    getMessage("api_errors.shipment.unauthorized")
            );
        }

        String status = request.getStatus();

        if (status == null || status.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_status")
            );
        }

        // =====================================================
        // PERSONAL COLLECTION RETURN
        // =====================================================

        if (isPersonalCollection) {

            boolean buyerHandover = "DELIVERED".equalsIgnoreCase(status);
            boolean sellerConfirmation = "RETURNED".equalsIgnoreCase(status);

            if (!buyerHandover && !sellerConfirmation) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.validation.invalid_status")
                );
            }

            // BUYER CONFIRMS THAT THE RETURNED ITEM HAS BEEN
            // HANDED OVER TO THE SELLER.
            if (buyerHandover) {

                if (!isBuyer && !isAdmin) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            getMessage("api_errors.shipment.unauthorized")
                    );
                }

                if (shipment.getShipmentStatus() != ShipmentStatus.AWAITING_SHIPMENT) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            getMessage("api_errors.shipment.validation.invalid_delivery_sequence")
                    );
                }

                Instant handoverTime = Instant.now();

                String token = UtilService.generateShipmentToken().getToken();

                if (token == null || token.isBlank()) {
                    throw new ResponseStatusException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            getMessage("api_errors.shipment.validation.invalid_token")
                    );
                }

                shipment.setDeliveredAt(handoverTime);
                shipment.setShipmentStatus(ShipmentStatus.DELIVERED);

                shipment.setReceiptConfirmationToken(token);
                shipment.setReceiptConfirmationTokenExpiresAt(
                        handoverTime.plus(2, ChronoUnit.DAYS)
                );
                shipment.setReceiptConfirmedAt(null);

                returnShipmentRepo.saveAndFlush(shipment);

                String sellerEmail = orderItem.getSeller()
                        .getUser()
                        .getUsername();

                String sellerName = orderItem.getSeller()
                        .getFullLegalName();

                String orderNumber = dispute.getOrderNumber();

                String productName = orderItem.getProductBrandSnapshot();

                emailNotificationService.sendReturnShipmentConfirmationToSeller(
                        sellerEmail,
                        sellerName,
                        orderNumber,
                        productName,
                        token
                );
            }

            // SELLER CONFIRMS RECEIPT THROUGH THE AUTHENTICATED FORM.
            else {

                if (!isSeller && !isAdmin) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            getMessage("api_errors.shipment.unauthorized")
                    );
                }

                if (shipment.getShipmentStatus() != ShipmentStatus.DELIVERED) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            getMessage("api_errors.shipment.validation.invalid_delivery_sequence")
                    );
                }

                if (shipment.getReceiptConfirmedAt() != null) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            getMessage("api_errors.shipment.already_delivered")
                    );
                }

                shipment.setReceiptConfirmedAt(Instant.now());
                shipment.setShipmentStatus(ShipmentStatus.RETURNED);

                shipment.setReceiptConfirmationToken(null);
                shipment.setReceiptConfirmationTokenExpiresAt(null);

                returnShipmentRepo.saveAndFlush(shipment);
            }

            return ResponseDto.<Boolean>builder()
                    .data(true)
                    .message(getMessage("api_responses.shipment.updated_success"))
                    .httpStatus(HttpStatus.OK.value())
                    .build();
        }

        // =====================================================
        // EXISTING COURIER RETURN WORKFLOW
        // =====================================================

        boolean isShipped = "SHIPPED".equalsIgnoreCase(status);
        boolean isDelivered = "DELIVERED".equalsIgnoreCase(status);
        boolean isReturned = "RETURNED".equalsIgnoreCase(status);

        if (!isShipped && !isDelivered && !isReturned) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_status")
            );
        }

        if (shipment.getShipmentStatus() == ShipmentStatus.DELIVERED
                || shipment.getShipmentStatus() == ShipmentStatus.RETURNED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.already_delivered")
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

            if (!isBuyer && !isAdmin) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        getMessage("api_errors.shipment.unauthorized")
                );
            }

            shipment.setShippedAt(requestedActionDate);
            shipment.setTrackingNumber(request.getTrackingNumber());

        } else {

            if (!isSeller && !isAdmin) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        getMessage("api_errors.shipment.unauthorized")
                );
            }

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

        boolean requiresConfirmation = isDelivered || isReturned;
        String token = null;

        if (requiresConfirmation) {
            token = UtilService.generateShipmentToken().getToken();

            shipment.setReceiptConfirmationToken(token);
            shipment.setReceiptConfirmationTokenExpiresAt(
                    Instant.now().plus(2, ChronoUnit.DAYS)
            );
        }

        ReturnShipment updatedShipment =
                returnShipmentRepo.saveAndFlush(shipment);

        if (requiresConfirmation) {
            String sellerEmail = orderItem.getSeller()
                    .getUser()
                    .getUsername();

            String sellerName = orderItem.getSeller()
                    .getFullLegalName();

            String orderNumber = dispute.getOrderNumber();

            String productName = orderItem.getProductBrandSnapshot();

            emailNotificationService.sendReturnShipmentConfirmationToSeller(
                    sellerEmail,
                    sellerName,
                    orderNumber,
                    productName,
                    token
            );
        }

        return ResponseDto.<Boolean>builder()
                .data(true)
                .message(getMessage("api_responses.shipment.updated_success"))
                .httpStatus(HttpStatus.OK.value())
                .build();
    }


    @Transactional
    public ResponseDto<Boolean> confirmPersonalCollectionReturnByToken(String token) {

        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_token")
            );
        }

        ReturnShipment shipment = returnShipmentRepo
                .findByReceiptConfirmationTokenForUpdate(token)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        getMessage("api_errors.shipment.validation.invalid_token")
                ));

        if (shipment.getReceiptConfirmationTokenExpiresAt() == null
                || !shipment.getReceiptConfirmationTokenExpiresAt().isAfter(Instant.now())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.token_expired")
            );
        }

        if (shipment.getReceiptConfirmedAt() != null
                || shipment.getShipmentStatus() == ShipmentStatus.RETURNED) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.already_delivered")
            );
        }

        if (shipment.getShipmentStatus() != ShipmentStatus.DELIVERED) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_delivery_sequence")
            );
        }

        OrderDispute dispute = shipment.getOrderDispute();

        if (dispute == null
                || dispute.getListingOrderItem() == null
                || !"personal_pickup".equalsIgnoreCase(
                dispute.getListingOrderItem().getShippingMethod()
        )) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.validation.invalid_status")
            );
        }

        shipment.setReceiptConfirmedAt(Instant.now());
        shipment.setShipmentStatus(ShipmentStatus.RETURNED);

        shipment.setReceiptConfirmationToken(null);
        shipment.setReceiptConfirmationTokenExpiresAt(null);

        returnShipmentRepo.saveAndFlush(shipment);

        return ResponseDto.<Boolean>builder()
                .data(true)
                .message(getMessage("api_responses.shipment.updated_success"))
                .httpStatus(HttpStatus.OK.value())
                .build();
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

        ReturnShipment shipment = returnShipmentRepo
                .findByReceiptConfirmationTokenForUpdate(token)
                .orElse(null);

        if (shipment == null) {
            return false;
        }

        Instant now = Instant.now();

        Instant expiresAt = shipment.getReceiptConfirmationTokenExpiresAt();

        if (expiresAt == null || !expiresAt.isAfter(now)) {
            return false;
        }

        if (shipment.getReceiptConfirmedAt() != null
                || shipment.getShipmentConfirmationStatus()
                == ShipmentConfirmationStatus.CONFIRMED) {
            return false;
        }

        ShipmentConfirmationStatus previousStatus =
                shipment.getShipmentConfirmationStatus();

        shipment.setReceiptConfirmedAt(now);
        shipment.setShipmentConfirmationStatus(
                ShipmentConfirmationStatus.CONFIRMED
        );

        shipment.setReceiptConfirmationTokenExpiresAt(now);
        shipment.setReceiptConfirmationToken(null);

        ReturnShipment returnShipment = returnShipmentRepo.save(shipment);

        Map<String, Object> metadata = new HashMap<>();

        metadata.put("returnShipmentId", returnShipment.getId());
        metadata.put("receiptConfirmedAt", now.toString());
        metadata.put("confirmationMethod", "TOKEN_LINK");

        if (returnShipment.getOrderDispute() != null) {
            metadata.put(
                    "orderDisputeId",
                    returnShipment.getOrderDispute().getId()
            );

            ListingOrderItem orderItem =
                    returnShipment.getOrderDispute().getListingOrderItem();

            if (orderItem != null) {
                metadata.put("orderItemId", orderItem.getId());

                if (orderItem.getListingOrder() != null) {
                    metadata.put(
                            "orderNumber",
                            orderItem.getListingOrder().getOrderNumber()
                    );
                }
            }
        }

        AuditEventCommand auditCommand = new AuditEventCommand(
                "RETURN_SHIPMENT",
                String.valueOf(returnShipment.getId()),
                "RETURN_SHIPMENT_RECEIPT_CONFIRMED",
                previousStatus != null ? previousStatus.name() : null,
                ShipmentConfirmationStatus.CONFIRMED.name(),
                AuditSource.API,
                "Receipt of returned item confirmed",
                metadata,
                null,
                null,
                null
        );

        businessAuditService.record(
                auditCommand,
                new AuditActor("SYSTEM", "SYSTEM")
        );

        log.info(
                "Return shipment receipt confirmed successfully. Shipment ID: {}",
                shipment.getId()
        );

        // Cancel order item and process refund.
        ListingOrderItem orderItem =
                returnShipment.getOrderDispute().getListingOrderItem();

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
                                        .shippedAt(shipment.getShippedAt())
                                        .itemSize(shipment.getItemSize().name())
                                 .shippingCostPayer(shipment.getListingOrderItem().getShippingCostPayer())
                                 .shippingMethod(shipment.getShippingMethod())
                                 .collectionAddress(shipment.getCollectionAddress())
                                        .trackingNumber(shipment.getTrackingNumber())
                                        .status(shipment.getShipmentStatus())
                                 .confirmationStatus(confirmation)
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
                                .confirmationStatus(shipment.getShipmentConfirmationStatus()!=null?shipment.getShipmentConfirmationStatus().name():null)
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


    /*
    @Transactional
    public boolean updateAndOrderCourierConfirmation(ShipmentConfirmationRequest request) {

        try{
            // 1. Guard clause for malformed or empty payloads
            if (request == null || request.getShipmentIds() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,getMessage("api_errors.shipment.missing_info"));
            }

            String token = request.getToken();

            SellerShipmentToken sellerShipmentToken= sellerShipmentTokenRepo.findByTokenForUpdate(token)
                    .orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST,getMessage("api_errors.shipment.invalid_token")));

            if(sellerShipmentToken.getExpiresAt().isBefore(Instant.now()) || sellerShipmentToken.getUsedAt()!=null){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,getMessage("api_errors.shipment.token_expired_or_used"));
            }
            //confirm token usage to prevent reuse
            sellerShipmentToken.setUsedAt(Instant.now());
            sellerShipmentToken.setShipmentConfirmationStatus(ShipmentConfirmationStatus.CONFIRMED);
            sellerShipmentTokenRepo.save(sellerShipmentToken);

            // 2.Construct the immutable string ONCE outside the loop
            var pickup = request.getPickupAddress();
            String sellerAddress = String.join(", ",
                    request.getName(),
                    pickup.getStreet(),
                    pickup.getPostalCode(),
                    pickup.getCity(),
                    pickup.getCountry()
            );

            // 3.  Fetch all shipments in a SINGLE database query round-trip
            List<SellerShipment> itemsToShip =
                    sellerShipmentRepo.findBySellerShipmentTokenToken(request.getToken());

            List<SellerShipment> confirmedShipments =
                    sellerShipmentRepo.findAllById(request.getShipmentIds());

            Set<Long> confirmedIds = confirmedShipments.stream()
                    .map(SellerShipment::getId)
                    .collect(Collectors.toSet());

            // orders to cancel because seller did not confirm
            List<SellerShipment> itemsToCancel = itemsToShip.stream()
                    .filter(item -> !confirmedIds.contains(item.getId()))
                    .toList();


            // 4. Update the entities in memory
            for (SellerShipment itemToShip : confirmedShipments) {
                itemToShip.setCollectionAddress(sellerAddress);
                itemToShip.setSellerComment(request.getComment());
                SellerShipment updateData =sellerShipmentRepo.save(itemToShip);

                if(itemToShip.getShippingMethod().equalsIgnoreCase("personal_pickup")){
                    String product = itemToShip.getListingOrderItem().getProductNameSnapshot();
                    String email = itemToShip.getListingOrderItem().getListingOrder().getBuyer().getUsername();
                    String name = itemToShip.getListingOrderItem().getListingOrder().getBuyerNameSnapshot();
                    String orderNumber = itemToShip.getListingOrderItem().getListingOrder().getOrderNumber();

                    //notify buyer of where and when to collect item
                    emailNotificationService.sendCollectionNotificationToBuyer(email,name,orderNumber,product
                            ,updateData.getCollectionAddress(),pickup.getContact(),updateData.getSellerComment());


                    //update seller on final steps after handing item to buyer
                    String sellerEmail = itemToShip.getListingOrderItem().getSeller().getUser().getUsername();
                    String sellerName= itemToShip.getListingOrderItem().getSellerNameSnapshot();
                    emailNotificationService.sendPersonalCollectionDeliveryInstructionToSeller(sellerEmail,sellerName,orderNumber,product);
                }
            }

            //cancel unfulfilled orders
            // 4. Update the entities in memory
            for (SellerShipment unConfirmedItem : itemsToCancel) {
                unConfirmedItem.setShipmentStatus(ShipmentStatus.CANCELLED);
                sellerShipmentRepo.save(unConfirmedItem);
            }

            itemsToCancel.stream().map(SellerShipment::getListingOrderItem)
                    .forEach(listingOrderService::cancelUnconfirmedShipment);
            return true;
        }catch (Exception e){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,e.getMessage());
        }
    }


     */


    @Transactional
    public boolean updateAndOrderCourierConfirmation(
            ShipmentConfirmationRequest request
    ) {

        if (request == null
                || request.getShipmentIds() == null
                || request.getShipmentIds().isEmpty()
                || request.getToken() == null
                || request.getPickupAddress() == null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.missing_info")
            );
        }

        Instant now = Instant.now();

        SellerShipmentToken sellerShipmentToken =
                sellerShipmentTokenRepo.findByTokenForUpdate(
                        request.getToken()
                ).orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api_errors.shipment.invalid_token")
                ));

        if (sellerShipmentToken.getExpiresAt().isBefore(now)
                || sellerShipmentToken.getUsedAt() != null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment.token_expired_or_used")
            );
        }

        List<SellerShipment> itemsToShip =
                sellerShipmentRepo.findBySellerShipmentTokenToken(
                        request.getToken()
                );

        if (itemsToShip.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    getMessage("No shipments found for this confirmation.")
            );
        }

        Set<Long> allowedIds = itemsToShip.stream()
                .map(SellerShipment::getId)
                .collect(Collectors.toSet());

        Set<Long> requestedIds = new HashSet<>(
                request.getShipmentIds()
        );

        if (requestedIds.size() != request.getShipmentIds().size()
                || !allowedIds.containsAll(requestedIds)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    getMessage("api_errors.shipment_token.no_items")
            );
        }

        AddressForm pickup = request.getPickupAddress();

        String sellerAddress = String.join(", ",
                request.getName(),
                pickup.getStreet(),
                pickup.getPostalCode(),
                pickup.getCity(),
                pickup.getCountry()
        );

        List<SellerShipment> confirmedShipments = itemsToShip.stream()
                .filter(item -> requestedIds.contains(item.getId()))
                .toList();

        List<SellerShipment> itemsToCancel = itemsToShip.stream()
                .filter(item -> !requestedIds.contains(item.getId()))
                .toList();

        List<Long> confirmedShipmentIds = new ArrayList<>();
        List<Long> cancelledShipmentIds = new ArrayList<>();

        Long sellerId = null;

        for (SellerShipment item : confirmedShipments) {

            if (item.getListingOrderItem() != null
                    && item.getListingOrderItem().getSeller() != null) {
                sellerId = item.getListingOrderItem().getSeller().getId();
            }

            ShipmentStatus previousStatus = item.getShipmentStatus();

            item.setCollectionAddress(sellerAddress);
            item.setSellerComment(request.getComment());

            String product = item.getListingOrderItem()
                    .getProductNameSnapshot();

            String email = item.getListingOrderItem()
                    .getListingOrder()
                    .getBuyer()
                    .getUsername();

            String name = item.getListingOrderItem()
                    .getListingOrder()
                    .getBuyerNameSnapshot();

            String orderNumber = item.getListingOrderItem()
                    .getListingOrder()
                    .getOrderNumber();

            /*
             * PERSONAL COLLECTION
             */
            if ("personal_pickup".equalsIgnoreCase(
                    item.getShippingMethod()
            )) {

                PersonalCollectionCodeResult result =
                        generatePersonalCollectionCode(item);

                Instant expiresAt = Instant.now()
                        .plus(7, ChronoUnit.DAYS);

                // Store only the hashed code.
                item.setCollectionCodeHash(
                        passwordEncoder.encode(result.code())
                );

                item.setCollectionCodeExpiresAt(expiresAt);
                item.setCollectionCodeAttempts(0);
                item.setCollectionCodeUsed(false);
                item.setCollectionConfirmedAt(null);

                SellerShipment savedShipment =
                        sellerShipmentRepo.save(item);

                confirmedShipmentIds.add(savedShipment.getId());

                // Audit seller confirmation of personal collection arrangements.
                Map<String, Object> metadata = new HashMap<>();

                metadata.put("shipmentId", savedShipment.getId());
                metadata.put("orderItemId",
                        savedShipment.getListingOrderItem().getId());
                metadata.put("orderNumber", orderNumber);
                metadata.put("buyerId",
                        savedShipment.getListingOrderItem()
                                .getListingOrder().getBuyer().getId());
                metadata.put("sellerId",
                        savedShipment.getListingOrderItem()
                                .getSeller().getId());
                metadata.put("shippingMethod", savedShipment.getShippingMethod());
                metadata.put("collectionAddress", savedShipment.getCollectionAddress());
                metadata.put("sellerComment", savedShipment.getSellerComment());
                metadata.put("confirmationMethod", "SELLER_SHIPMENT_TOKEN");

                AuditEventCommand auditCommand = new AuditEventCommand(
                        "SELLER_SHIPMENT",
                        String.valueOf(savedShipment.getId()),
                        "SELLER_SHIPMENT_CONFIRMED",
                        previousStatus != null ? previousStatus.name() : null,
                        savedShipment.getShipmentStatus() != null
                                ? savedShipment.getShipmentStatus().name()
                                : null,
                        AuditSource.API,
                        "Seller confirmed personal collection arrangements",
                        metadata,
                        null,
                        null,
                        null
                );

                businessAuditService.record(
                        auditCommand,
                        new AuditActor(
                                savedShipment.getListingOrderItem()
                                        .getSeller().getUser().getId().toString(),
                                "USER"
                        )
                );

                // Audit collection code issuance.
                Map<String, Object> collectionMetadata = new HashMap<>();

                collectionMetadata.put("shipmentId", savedShipment.getId());
                collectionMetadata.put("orderItemId",
                        savedShipment.getListingOrderItem().getId());
                collectionMetadata.put("orderNumber", orderNumber);
                collectionMetadata.put("collectionCodeExpiresAt",
                        expiresAt.toString());
                collectionMetadata.put("codeLength", 6);
                collectionMetadata.put("collectionMethod", "PERSONAL_PICKUP");

                AuditEventCommand collectionAudit = new AuditEventCommand(
                        "SELLER_SHIPMENT",
                        String.valueOf(savedShipment.getId()),
                        "PERSONAL_COLLECTION_CODE_ISSUED",
                        null,
                        "ISSUED",
                        AuditSource.SYSTEM,
                        "Personal collection code generated for buyer",
                        collectionMetadata,
                        null,
                        null,
                        null
                );

                businessAuditService.record(
                        collectionAudit,
                        new AuditActor("SYSTEM", "SYSTEM")
                );

                // Send the actual six-digit code to the buyer.
                emailNotificationService.sendPersonalCollectionCodeToBuyer(
                        email,
                        name,
                        orderNumber,
                        product,
                        result.code(),
                        expiresAt
                );

                // Notify buyer of collection arrangements.
                emailNotificationService.sendCollectionNotificationToBuyer(
                        email,
                        name,
                        orderNumber,
                        product,
                        savedShipment.getCollectionAddress(),
                        pickup.getContact(),
                        savedShipment.getSellerComment()
                );

                // Notify seller of the collection procedure.
                String sellerEmail = item.getListingOrderItem()
                        .getSeller()
                        .getUser()
                        .getUsername();

                String sellerName = item.getListingOrderItem()
                        .getSellerNameSnapshot();

                emailNotificationService
                        .sendPersonalCollectionDeliveryInstructionToSeller(
                                sellerEmail,
                                sellerName,
                                orderNumber,
                                product
                        );

            } else {

                /*
                 * COURIER SHIPMENT
                 */
                SellerShipment savedShipment =
                        sellerShipmentRepo.save(item);

                confirmedShipmentIds.add(savedShipment.getId());

                Map<String, Object> metadata = new HashMap<>();

                metadata.put("shipmentId", savedShipment.getId());
                metadata.put("orderItemId",
                        savedShipment.getListingOrderItem().getId());
                metadata.put("orderNumber",
                        savedShipment.getListingOrderItem()
                                .getListingOrder().getOrderNumber());
                metadata.put("buyerId",
                        savedShipment.getListingOrderItem()
                                .getListingOrder().getBuyer().getId());
                metadata.put("sellerId",
                        savedShipment.getListingOrderItem()
                                .getSeller().getId());
                metadata.put("shippingMethod", savedShipment.getShippingMethod());
                metadata.put("collectionAddress", savedShipment.getCollectionAddress());
                metadata.put("sellerComment", savedShipment.getSellerComment());
                metadata.put("confirmationMethod", "SELLER_SHIPMENT_TOKEN");

                AuditEventCommand auditCommand = new AuditEventCommand(
                        "SELLER_SHIPMENT",
                        String.valueOf(savedShipment.getId()),
                        "SELLER_SHIPMENT_CONFIRMED",
                        previousStatus != null ? previousStatus.name() : null,
                        savedShipment.getShipmentStatus() != null
                                ? savedShipment.getShipmentStatus().name()
                                : null,
                        AuditSource.API,
                        "Seller confirmed courier shipment arrangements",
                        metadata,
                        null,
                        null,
                        null
                );

                businessAuditService.record(
                        auditCommand,
                        new AuditActor(
                                savedShipment.getListingOrderItem()
                                        .getSeller().getUser().getId().toString(),
                                "USER"
                        )
                );
            }
        }

        /*
         * Cancel shipments not selected by the seller.
         */
        for (SellerShipment item : itemsToCancel) {

            ShipmentStatus previousStatus = item.getShipmentStatus();

            item.setShipmentStatus(ShipmentStatus.CANCELLED);

            SellerShipment savedShipment =
                    sellerShipmentRepo.save(item);

            cancelledShipmentIds.add(savedShipment.getId());

            if (savedShipment.getListingOrderItem() != null
                    && savedShipment.getListingOrderItem().getSeller() != null) {
                sellerId = savedShipment.getListingOrderItem()
                        .getSeller().getId();
            }

            Map<String, Object> metadata = new HashMap<>();

            metadata.put("shipmentId", savedShipment.getId());
            metadata.put("orderItemId",
                    savedShipment.getListingOrderItem().getId());
            metadata.put("orderNumber",
                    savedShipment.getListingOrderItem()
                            .getListingOrder().getOrderNumber());
            metadata.put("sellerId",
                    savedShipment.getListingOrderItem().getSeller().getId());
            metadata.put("cancellationReason", "NOT_SELECTED_BY_SELLER");

            AuditEventCommand auditCommand = new AuditEventCommand(
                    "SELLER_SHIPMENT",
                    String.valueOf(savedShipment.getId()),
                    "SELLER_SHIPMENT_CANCELLED",
                    previousStatus != null ? previousStatus.name() : null,
                    ShipmentStatus.CANCELLED.name(),
                    AuditSource.API,
                    "Seller did not select shipment for confirmation",
                    metadata,
                    null,
                    null,
                    null
            );

            businessAuditService.record(
                    auditCommand,
                    new AuditActor(
                            savedShipment.getListingOrderItem()
                                    .getSeller().getUser().getId().toString(),
                            "USER"
                    )
            );
        }

        itemsToCancel.stream()
                .map(SellerShipment::getListingOrderItem)
                .forEach(listingOrderService::cancelUnconfirmedShipment);

        /*
         * Audit the complete batch confirmation.
         */
        Map<String, Object> batchMetadata = new HashMap<>();

        batchMetadata.put("sellerId", sellerId);
        batchMetadata.put("totalShipments", itemsToShip.size());
        batchMetadata.put("confirmedShipmentIds", confirmedShipmentIds);
        batchMetadata.put("cancelledShipmentIds", cancelledShipmentIds);
        batchMetadata.put("confirmedAt", now.toString());

        AuditEventCommand batchAudit = new AuditEventCommand(
                "SELLER_SHIPMENT_BATCH",
                String.valueOf(sellerShipmentToken.getId()),
                "SELLER_SHIPMENT_BATCH_CONFIRMED",
                null,
                ShipmentConfirmationStatus.CONFIRMED.name(),
                AuditSource.API,
                "Seller completed shipment confirmation batch",
                batchMetadata,
                null,
                null,
                null
        );

        businessAuditService.record(
                batchAudit,
                sellerId != null
                        ? new AuditActor(
                        confirmedShipments.isEmpty()
                                ? String.valueOf(sellerId)
                                : String.valueOf(confirmedShipments.get(0)
                                .getListingOrderItem()
                                .getSeller().getUser().getId()),
                        "USER"
                )
                        : new AuditActor("SYSTEM", "SYSTEM")
        );

        /*
         * Consume confirmation token only after processing succeeds.
         */
        sellerShipmentToken.setUsedAt(Instant.now());

        sellerShipmentToken.setShipmentConfirmationStatus(
                ShipmentConfirmationStatus.CONFIRMED
        );

        sellerShipmentTokenRepo.save(sellerShipmentToken);

        return true;
    }


}
