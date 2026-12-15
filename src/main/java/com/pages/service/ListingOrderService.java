package com.pages.service;

import com.pages.dto.CartItemDto;
import com.pages.dto.CartResponse;
import com.pages.dto.OrderDto;
import com.pages.dto.OrderPageDto;
import com.pages.enums.*;
import com.pages.model.*;
import com.pages.repository.*;
import com.pages.specs.ListingOrderSpecs;
import jakarta.transaction.Transactional;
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
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;


@Slf4j
@Service
@RequiredArgsConstructor
public class ListingOrderService {


    private final ListingOrderRepo listingOrderRepo;
    private final ListingOrderItemRepo listingOrderItemRepo;
    private final AppUserDetailsService appUserDetailsService;
    private final CartService cartService;
    private final InventoryItemRepo inventoryItemRepo;
    private final PayoutProcessingService payoutProcessingService;
    private final SellerProfileService sellerProfileService;
    private final SellerShipmentRepo sellerShipmentRepo;
    private final MessageSource messageSource;
    private final PaymentRepo paymentRepo;
    private final OrderConfirmationExceptionRepo orderConfirmationExceptionRepo;
    private final OrderReturnService orderReturnService;



    private String getMessage(String code) {
        return messageSource.getMessage(
                code,
                null,
                LocaleContextHolder.getLocale()
        );
    }

   @Transactional
   public ListingOrder createBuyerOrder(Jwt jwt) {

       if (jwt == null) {
           throw new ResponseStatusException(
                   HttpStatus.UNAUTHORIZED,
                   getMessage("error.order.authenticate_failed")
           );
       }

       CartResponse cart = cartService.getCart(jwt);

       if (cart == null ||
               cart.getCartItemList() == null ||
               cart.getCartItemList().isEmpty()) {

           throw new ResponseStatusException(
                   HttpStatus.BAD_REQUEST,
                   getMessage("error.order.cart_empty")
           );
       }

       if (cart.getAddress() == null) {
           throw new ResponseStatusException(
                   HttpStatus.BAD_REQUEST,
                   getMessage("error.order.shipping_address_required")
           );
       }

       String permanentShippingAddress = String.join(
               ", ",
               cart.getAddress().street().trim(),
               cart.getAddress().postalCode().trim(),
               cart.getAddress().city().trim(),
               cart.getAddress().country().trim(),
               cart.getAddress().contact()
       );

       AppUser buyer = appUserDetailsService.getAppUserId(
               cart.getBuyerId()
       );

       String orderNumber = "DR-" +
               UUID.randomUUID().toString()
                       .substring(0, 8)
                       .toUpperCase();

       BigDecimal subTotal = cart.getCartItemList().stream()
               .map(CartItemDto::getPrice)
               .reduce(BigDecimal.ZERO, BigDecimal::add);

       BigDecimal serviceCharge = cart.getCartItemList().stream()
               .map(CartItemDto::getServiceCharge)
               .reduce(BigDecimal.ZERO, BigDecimal::add);

       BigDecimal shippingCharge = cart.getCartItemList().stream()
               .map(CartItemDto::getShipping)
               .reduce(BigDecimal.ZERO, BigDecimal::add);

       BigDecimal orderTotal = subTotal
               .add(serviceCharge)
               .add(shippingCharge);

       // Validate and lock inventory before creating order.
       Map<Long, InventoryItem> lockedInventory = new HashMap<>();

       List<Long> inventoryIds = cart.getCartItemList().stream()
               .map(CartItemDto::getInventoryId)
               .distinct()
               .sorted()
               .toList();

       Instant now = Instant.now();

       for (Long inventoryId : inventoryIds) {

           InventoryItem inventoryItem =
                   inventoryItemRepo.findByIdForUpdate(inventoryId)
                           .orElseThrow(() ->
                                   new ResponseStatusException(
                                           HttpStatus.CONFLICT,
                                           getMessage("error.order.product_not_found")
                                   )
                           );

           boolean available =
                   inventoryItem.getStatus() == InventoryStatus.AVAILABLE;

           boolean reservedByBuyer =
                   inventoryItem.getStatus() == InventoryStatus.RESERVED
                           && buyer.getId().equals(inventoryItem.getReservedBy())
                           && inventoryItem.getReservedUntil() != null
                           && inventoryItem.getReservedUntil().isAfter(now);

           boolean reservationExpired =
                   inventoryItem.getStatus() == InventoryStatus.RESERVED
                           && inventoryItem.getReservedUntil() != null
                           && !inventoryItem.getReservedUntil().isAfter(now);

           if (!available && !reservedByBuyer && !reservationExpired) {
               throw new ResponseStatusException(
                       HttpStatus.CONFLICT,
                       getMessage("error.order.product_unavailable")
               );
           }

           lockedInventory.put(inventoryId, inventoryItem);
       }

       ListingOrder listingOrder = ListingOrder.builder()
               .orderNumber(orderNumber)
               .buyer(buyer)
               .buyerNameSnapshot(
                       buyer.getFirstName() + " " + buyer.getLastName()
               )
               .shippingAddress(permanentShippingAddress)
               .orderTotal(orderTotal)
               .shippingMethod(cart.getShippingMethod())
               .currency("PLN")
               .orderStatus(OrderStatus.PROCESSING)
               .build();

       ListingOrder orderHeader =
               listingOrderRepo.save(listingOrder);

       for (CartItemDto cartItem : cart.getCartItemList()) {

           InventoryItem inventoryItem =
                   lockedInventory.get(cartItem.getInventoryId());

           inventoryItem.setStatus(InventoryStatus.RESERVED);
           inventoryItem.setReservedBy(buyer.getId());
           inventoryItem.setReservedUntil(
                   now.plus(15, ChronoUnit.MINUTES)
           );

           String sellerName =
                   inventoryItem.getSeller().getUser().getFirstName()
                           + " "
                           + inventoryItem.getSeller().getUser().getLastName();

           ListingOrderItem orderItem = ListingOrderItem.builder()
                   .listingOrder(orderHeader)
                   .listingId(cartItem.getListingId())
                   .seller(inventoryItem.getSeller())
                   .serviceCharge(cartItem.getServiceCharge())
                   .sellerNameSnapshot(sellerName)
                   .shippingMethod(cart.getShippingMethod())
                   .shippingCostPayer(inventoryItem.getShippingCostPayer().name())
                   .quantity(cartItem.getQuantity())
                   .productBrandSnapshot(
                           inventoryItem.getProductCatalog()
                                   .getBrand().getName()
                   )
                   .productConditionSnapshot(
                           inventoryItem.getProductCondition().getName()
                   )
                   .productNameSnapshot(
                           inventoryItem.getProductCatalog().getName()
                   )
                   .sellerPrice(cartItem.getPrice())
                   .inventoryItem(inventoryItem)
                   .shippingCost(cartItem.getShipping())
                   .orderItemStatus(OrderItemStatus.PROCESSING)
                   .build();

           orderHeader.addItem(orderItem);
       }

       return listingOrderRepo.save(orderHeader);
   }

    @Transactional
    public boolean validateItemDelivery(String token) {
        ListingOrderItem orderItem =
                listingOrderItemRepo
                        .findByReceiptConfirmationTokenForUpdate(token)
                        .orElse(null);

        if (orderItem == null) {
            return false;
        }

        if (orderItem.getReceiptConfirmationStatus()
                == ReceiptConfirmationStatus.CONFIRMED) {
            return true;
        }

        Instant now = Instant.now();
        Instant expiresAt = orderItem.getReceiptConfirmationTokenExpiresAt();

// Token missing or confirmation deadline has passed.
        if (expiresAt == null || !expiresAt.isAfter(now)) {
            return false;
        }

// Receipt has already been confirmed.
        if (orderItem.getReceiptConfirmedAt() != null) {
            return false;
        }

        orderItem.setReceiptConfirmedAt(now);
        orderItem.setReceiptConfirmationTokenExpiresAt(now);
        orderItem.setReceiptConfirmationStatus(
                ReceiptConfirmationStatus.CONFIRMED
        );

        ListingOrderItem savedItem = listingOrderItemRepo.save(orderItem);

        payoutProcessingService.approvedPayout(savedItem);

        return true;
    }


    @Transactional
    public void validateItemDeliveryAndApprovePayout() {

        List<ListingOrderItem> items =
                listingOrderItemRepo.findAllUnconfirmedPaidItemsForUpdate(
                        Instant.now(),
                        OrderItemStatus.PAID
                );

        if (items.isEmpty()) {
            return;
        }

        Instant now = Instant.now();

        for (ListingOrderItem item : items) {
            item.setReceiptConfirmedAt(now);
            item.setReceiptConfirmationStatus(
                    ReceiptConfirmationStatus.CONFIRMED
            );
            item.setReceiptConfirmationTokenExpiresAt(now);

            //log automatic confirmation
            OrderConfirmationException orderConfirmationException = OrderConfirmationException.builder()
                    .confirmedAt(now)
                    .status("CONFIRMED")
                    .orderItemId(item.getId())
                    .reason("Buyer did not confirm within the confirmation windown and did not file a complaint")
                    .build();
            orderConfirmationExceptionRepo.save(orderConfirmationException);

            listingOrderItemRepo.save(item);
            payoutProcessingService.approvedPayout(item);

        }
    }

    @Transactional
    public void validateSellerUnConfirmedOrderForRefund() {


        Instant now = Instant.now();

        List<SellerShipment> unconfirmedShipments =
                sellerShipmentRepo.findAllExpiredUnconfirmedShipmentForUpdate(now);


        for (SellerShipment shipment : unconfirmedShipments) {
            ListingOrderItem item = shipment.getListingOrderItem();

            // Skip items already cancelled or otherwise processed.
            if (item == null
                    || item.getOrderItemStatus() != OrderItemStatus.PAID
                    || shipment.getShipmentStatus() == ShipmentStatus.CANCELLED) {
                continue;
            }


            // Cancel only the affected item.
            item.setOrderItemStatus(OrderItemStatus.CANCELLED);
            listingOrderItemRepo.save(item);

            // Return inventory only if it is still marked SOLD.
            InventoryItem inventoryItem = item.getInventoryItem();

            if (inventoryItem != null
                    && inventoryItem.getStatus() == InventoryStatus.SOLD) {
                inventoryItem.setStatus(InventoryStatus.AVAILABLE);
                inventoryItemRepo.save(inventoryItem);
            }

            // Cancel the seller shipment.
            shipment.setShipmentStatus(ShipmentStatus.CANCELLED);
            sellerShipmentRepo.save(shipment);

            // Record the actual reason for cancellation.
            OrderConfirmationException exception =
                    OrderConfirmationException.builder()
                            .confirmedAt(now)
                            .status("CANCELLED")
                            .orderItemId(item.getId())
                            .reason(
                                    "Seller did not confirm the shipment "
                                            + "within the required confirmation window"
                            )
                            .build();

            orderConfirmationExceptionRepo.save(exception);

            ListingOrder order = item.getListingOrder();


            boolean isAllRefunded = order.getItems().stream()
                    .allMatch(orderItem->orderItem.getOrderItemStatus().equals(OrderItemStatus.CANCELLED));

            if(isAllRefunded){
                order.setOrderStatus(OrderStatus.CANCELLED);
                listingOrderRepo.save(order);
            }
            // Refund the affected item or the full payment.
            paymentRepo.findByListingOrderIdAndStatus(
                            order.getId(), PaymentStatus.PAID)
                    .ifPresent(payment -> {
                        payoutProcessingService
                                .createRefundForUnconfirmedOrderItem(
                                        payment, item);
                        sellerProfileService.updateSellerTotalPayoutWithRefund(item);
                    });
        }
    }

    @Transactional
    public void executeBuyerReturnItemRefund(ListingOrderItem orderItem) {


        // Cancel only the affected item.
        orderItem.setOrderItemStatus(OrderItemStatus.RETURNED);
        listingOrderItemRepo.save(orderItem);

        // Return inventory only if it is still marked SOLD.
        InventoryItem inventoryItem = orderItem.getInventoryItem();

        if (inventoryItem != null
                && inventoryItem.getStatus() == InventoryStatus.SOLD) {
            inventoryItem.setStatus(InventoryStatus.AVAILABLE);
            inventoryItemRepo.save(inventoryItem);
        }

        ListingOrder order = orderItem.getListingOrder();


        boolean isAllRefunded = order.getItems().stream()
                .allMatch(item->orderItem.getOrderItemStatus().equals(OrderItemStatus.RETURNED));

        if(isAllRefunded){
            order.setOrderStatus(OrderStatus.REFUNDED);
            listingOrderRepo.save(order);
        }
        // Refund the affected item or the full payment.
        paymentRepo.findByListingOrderIdAndStatus(
                        order.getId(), PaymentStatus.PAID)
                .ifPresent(payment -> {
                    payoutProcessingService
                            .createRefundForReturnedOrderItem(
                                    payment, orderItem);
                    sellerProfileService.updateSellerTotalPayoutWithRefund(orderItem);
                });

    }

    @Transactional
    public void cancelUnconfirmedShipment(ListingOrderItem item) {
        // Skip items already cancelled or otherwise processed.
        if (item == null
                || item.getOrderItemStatus() != OrderItemStatus.PAID)
        {
           return;
        }


        // Cancel only the affected item.
        item.setOrderItemStatus(OrderItemStatus.CANCELLED);
        listingOrderItemRepo.save(item);

        // Return inventory only if it is still marked SOLD.
        InventoryItem inventoryItem = item.getInventoryItem();

        if (inventoryItem != null
                && inventoryItem.getStatus() == InventoryStatus.SOLD) {
            inventoryItem.setStatus(InventoryStatus.AVAILABLE);
            inventoryItemRepo.save(inventoryItem);
        }
        Instant now = Instant.now();

        // Record the actual reason for cancellation.
        OrderConfirmationException exception =
                OrderConfirmationException.builder()
                        .confirmedAt(now)
                        .status("CANCELLED")
                        .orderItemId(item.getId())
                        .reason(
                                "Seller did not confirm the shipment "
                                        + "within the required confirmation window"
                        )
                        .build();

        orderConfirmationExceptionRepo.save(exception);

        ListingOrder order = item.getListingOrder();
        log.info("Order has :{} items",order.getItems().size());

        boolean isAllRefunded = order.getItems().stream()
                .allMatch(orderItem->orderItem.getOrderItemStatus().equals(OrderItemStatus.CANCELLED));

        if(isAllRefunded){
            order.setOrderStatus(OrderStatus.CANCELLED);
            listingOrderRepo.save(order);
        }
        // Refund the affected item or the full payment.
        paymentRepo.findByListingOrderIdAndStatus(
                        order.getId(), PaymentStatus.PAID)
                .ifPresent(payment -> {
                    payoutProcessingService
                            .createRefundForUnconfirmedOrderItem(
                                    payment, item);
                    sellerProfileService.updateSellerTotalPayoutWithRefund(item);
                });


    }

    public BigDecimal totalSales(Instant date,OrderStatus status){
        return listingOrderRepo.sumOrderTotalByCreatedAtBeforeAndOrderStatus(date,status);
    }

    public Long totalOrders(Instant date){
        return listingOrderRepo.countByOrderStatusAndCreatedAtBefore(OrderStatus.PAID,date);
    }

    @Transactional
    public void cleanUpAbandonOrders() {

        Instant now = Instant.now();

        List<ListingOrderItem> items =
                listingOrderItemRepo.findAllByOrderStatusForUpdate(
                        OrderItemStatus.PROCESSING
                );

        if (items.isEmpty()) {
            return;
        }

        for (ListingOrderItem item : items) {

            log.info("Processing listing order item: {}", item.getId());

            ListingOrder order = item.getListingOrder();
            InventoryItem inventoryItem = item.getInventoryItem();

            List<Payment> payments =
                    paymentRepo.findByListingOrderId(order.getId());

            if (!payments.isEmpty()) {

                boolean allPaymentsRefunded = payments.stream()
                        .allMatch(payment ->
                                payment.getStatus() == PaymentStatus.REFUNDED
                        );

                // Leave other payment states to the payment cleanup service.
                if (!allPaymentsRefunded) {
                    continue;
                }

            } else {

                // Allow the buyer to complete payment before cancelling.
                if (inventoryItem.getReservedUntil() == null
                        || inventoryItem.getReservedUntil().isAfter(now)) {
                    continue;
                }
            }

            item.setOrderItemStatus(OrderItemStatus.CANCELLED);

            // Release inventory for both refunded and abandoned orders.
            if (inventoryItem.getStatus() == InventoryStatus.RESERVED) {

                inventoryItem.setStatus(InventoryStatus.AVAILABLE);
                inventoryItem.setReservedBy(null);
                inventoryItem.setReservedUntil(null);
            }

            log.info(
                    "Completed cancelling listing order item: {}",
                    item.getId()
            );
        }
    }

    public boolean isDeliveryConfirmedAlready(String token) {
        ListingOrderItem orderItem =
                listingOrderItemRepo
                        .findByReceiptConfirmationToken(token)
                        .orElse(null);

        if (orderItem == null) {
            return false;
        }
        return orderItem.getReceiptConfirmationStatus()==ReceiptConfirmationStatus.CONFIRMED;
    }

    public void save(ListingOrderItem listingOrderItem){
        listingOrderItemRepo.save(listingOrderItem);
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    private OrderPageDto getStoreOrders(Jwt jwt, int page , int size){
        if(jwt!=null){
            AppUser buyer = appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            List<String> roles = jwt.getClaimAsStringList("ROLE");

            boolean isAdmin = roles.contains("ROLE_ADMIN");
            if(isAdmin){
                Pageable pageable = PageRequest.of(
                        page-1,
                        size,
                        Sort.by(Sort.Direction.DESC, "createdAt")
                );

                Page<OrderDto> orders= listingOrderItemRepo.findAll(pageable).map(order->{
                    String sellerName =appUserDetailsService.getUsernameById(order.getSeller().getUser().getId());

                    return OrderDto.builder()
                            .id(order.getListingOrder().getId())
                            .orderNumber(order.getListingOrder().getOrderNumber())
                            .price(order.getListingOrder().getOrderTotal())
                            .serviceCharge(order.getServiceCharge())
                            .orderStatus(order.getListingOrder().getOrderStatus())
                            .paidAt(order.getListingOrder().getPaidAt())
                            .buyer(order.getListingOrder().getBuyerNameSnapshot())
                            .currency(order.getListingOrder().getCurrency())
                            .seller(sellerName)
                            .build();
                });
                return OrderPageDto.builder()
                        .orders(orders.getContent())
                        .totalElements(orders.getTotalElements())
                        .totalPages(orders.getTotalPages())
                        .page(orders.getNumber())
                        .pageSize(orders.getSize())
                        .build();
            }
        }
        return OrderPageDto.builder()
                .build();
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public OrderPageDto myPurchases(Jwt jwt,String query, int page , int size){
        if(jwt!=null){
            AppUser buyer = appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            Long buyerId = buyer.getId();
            Pageable pageable = PageRequest.of(page-1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );
            Specification<ListingOrder> specification = Specification
                    .where(ListingOrderSpecs.hasBuyerId(buyerId))
                    .and(ListingOrderSpecs.hasSearchItemInListingOrder(query));

            Page<OrderDto> orders =listingOrderRepo.findAll(specification, pageable).map(order->{
                BigDecimal shippingCost = order.getItems().stream().map(ListingOrderItem::getShippingCost)
                        .reduce(BigDecimal.ZERO,BigDecimal::add);
                BigDecimal totalValue = order.getItems().stream().map(ListingOrderItem::getSellerPrice)
                        .reduce(BigDecimal.ZERO,BigDecimal::add);
                BigDecimal totalServiceCharge = order.getItems().stream().map(ListingOrderItem::getServiceCharge)
                        .reduce(BigDecimal.ZERO,BigDecimal::add);
                return OrderDto.builder()
                        .id(order.getId())
                        .orderNumber(order.getOrderNumber())
                        .price(totalValue)
                        .orderStatus(order.getOrderStatus())
                        .currency(order.getCurrency())
                        .shipping(shippingCost)
                        .serviceCharge(totalServiceCharge)
                        .createdAt(order.getCreatedAt())
                        .seller("Private person")
                        .buyer(order.getBuyerNameSnapshot())
                        .paidAt(order.getPaidAt())
                        .build();
            });
            return OrderPageDto.builder()
                    .orders(orders.getContent())
                    .totalElements(orders.getTotalElements())
                    .totalPages(orders.getTotalPages())
                    .accumulatedItems(getAccumulatedItemsFromPage(orders.getNumber(),orders.getSize(),orders.getTotalElements()))
                    .page(orders.getNumber())
                    .pageSize(orders.getSize())
                    .build();
        }
        return OrderPageDto.builder()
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
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public OrderPageDto storeOrders(Jwt jwt,String query,int page , int size){
        if(jwt!=null){
            Pageable pageable = PageRequest.of(page-1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Specification<ListingOrderItem> specification = Specification
                    .where(ListingOrderSpecs.hasSearchItemInListingOrderItem(query));

            Page<OrderDto> orders =listingOrderItemRepo.findAll(specification,pageable).map(orderItem->{
                String buyer = appUserDetailsService.getUsernameById(orderItem.getListingOrder().getBuyer().getId());
                return OrderDto.builder()
                        .id(orderItem.getListingOrder().getId())
                        .orderNumber(orderItem.getListingOrder().getOrderNumber())
                        .price(orderItem.getSellerPrice())
                        .serviceCharge(orderItem.getServiceCharge())
                        .shipping(orderItem.getShippingCost())
                        .productName(orderItem.getProductNameSnapshot())
                        .orderStatus(orderItem.getListingOrder().getOrderStatus())
                        .currency(orderItem.getListingOrder().getCurrency())
                        .createdAt(orderItem.getCreatedAt())
                        .seller(orderItem.getSellerNameSnapshot())
                        .buyer(buyer)
                        .paidAt(orderItem.getListingOrder().getPaidAt())
                        .build();
            });
            return OrderPageDto.builder()
                    .orders(orders.getContent())
                    .totalElements(orders.getTotalElements())
                    .totalPages(orders.getTotalPages())
                    .accumulatedItems(getAccumulatedItemsFromPage(orders.getNumber(),orders.getSize(),orders.getTotalElements()))
                    .page(orders.getNumber())
                    .pageSize(orders.getSize())
                    .build();
        }
        return OrderPageDto.builder()
                .build();
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public OrderPageDto mySales(Jwt jwt, String query,int page , int size){
        if(jwt!=null){
            AppUser user = appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            SellerProfile sellerProfile = sellerProfileService.getSellerProfile(user.getId());
            if(sellerProfile ==null){
                return OrderPageDto.builder().build();
            }
            Long sellerId =sellerProfile.getId();

            Pageable pageable = PageRequest.of(page-1,
                    size,
                    Sort.by(Sort.Direction.DESC, "createdAt")
            );

            Specification<ListingOrderItem> specification = Specification
                    .where(ListingOrderSpecs.hasSellerId(sellerId))
                    .and(ListingOrderSpecs.hasSearchItemInListingOrderItem(query));


            Page<OrderDto> orders =listingOrderItemRepo.findAll(specification,pageable).map(orderItem->{
                return OrderDto.builder()
                        .id(orderItem.getId())
                        .orderNumber(orderItem.getListingOrder().getOrderNumber())
                        .price(orderItem.getSellerPrice())
                        .serviceCharge(orderItem.getServiceCharge())
                        .shipping(orderItem.getShippingCost())
                        .orderItemStatus(orderItem.getOrderItemStatus())
                        .currency(orderItem.getListingOrder().getCurrency())
                        .createdAt(orderItem.getCreatedAt())
                        .productName(orderItem.getProductNameSnapshot())
                        .shippingMethod(orderItem.getShippingMethod())
                        .seller(orderItem.getSellerNameSnapshot())
                        .buyer("Private person")
                        .paidAt(orderItem.getListingOrder().getPaidAt())
                        .build();
            });
            return OrderPageDto.builder()
                    .orders(orders.getContent())
                    .totalElements(orders.getTotalElements())
                    .totalPages(orders.getTotalPages())
                    .page(orders.getNumber())
                    .accumulatedItems(getAccumulatedItemsFromPage(orders.getNumber(),orders.getSize(),orders.getTotalElements()))
                    .pageSize(orders.getSize())
                    .build();
        }
        return OrderPageDto.builder()
                .build();
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<OrderDto> myBuyingDetails(Jwt jwt,Long orderId){
        if(jwt!=null){
            List<OrderDto> dataToSend = new ArrayList<>();
            ListingOrder order =listingOrderRepo.findById(orderId).orElse(null);
            if(order!=null){
               // String user = appUserDetailsService.getUsernameById(order.getBuyer().getId());
                for(ListingOrderItem item :order.getItems()){
                    SellerShipment shipment= sellerShipmentRepo.findByListingOrderItemId(item.getId()).orElse(null);
                    String trackingNumber  =null;
                    String shipmentStatus = "";
                    Instant updatedAt = null;
                    if(shipment!=null){
                        trackingNumber = shipment.getTrackingNumber();
                        shipmentStatus = shipment.getShipmentStatus().name();
                        if(shipmentStatus.equals(ShipmentStatus.DELIVERED.name())){
                            updatedAt = shipment.getDeliveredAt();
                        }else if(shipmentStatus.equals(ShipmentStatus.SHIPPED.name())){
                            updatedAt = shipment.getShippedAt();
                        }else{
                            updatedAt = shipment.getModifiedAt();
                        }
                    }else{
                        updatedAt = order.getModifiedAt();
                    }
                    OrderDto dto= OrderDto.builder()
                            .id(item.getId())
                            .orderNumber(order.getOrderNumber())
                            .price(item.getSellerPrice())
                            .serviceCharge(item.getServiceCharge())
                            .shipping(item.getShippingCost())
                            .orderStatus(order.getOrderStatus())
                            .currency(order.getCurrency())
                            .createdAt(item.getCreatedAt())
                            .trackingNumber(trackingNumber)
                            .productName(item.getProductNameSnapshot())
                            .deliveryStatus(shipmentStatus)
                            .orderItemStatus(item.getOrderItemStatus())
                            .deliveryUpdatedAt(updatedAt)
                            .seller("Private person")
                            .buyer(item.getListingOrder().getBuyerNameSnapshot())
                            .paidAt(order.getPaidAt())
                            .build();
                    dataToSend.add(dto);
                }
            }
            return dataToSend;
        }
        return List.of();
    }
    public Long totalOrders(Jwt jwt){
        if(jwt!=null){
            return listingOrderRepo.count();
        }
        return 0L;
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Long totalUserOrders(Jwt jwt){
        if(jwt!=null){
            Long currentUserId = appUserDetailsService.getAppUserByUsername(jwt.getSubject()).getId();
            return listingOrderRepo.countByBuyerIdAndOrderStatus(currentUserId,OrderStatus.PAID);
        }
        return 0L;
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Long mySalesCount(Jwt jwt){
        if(jwt!=null){
            AppUser appUser=  appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            SellerProfile seller = sellerProfileService.getSellerProfile(appUser.getId());
            if(seller!=null){
                return  listingOrderItemRepo.countBySellerIdAndListingOrderOrderStatus(seller.getId(),OrderStatus.PAID);
            }
            return 0L;
        }
        return 0L;
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Long mySalesCancelledCount(Jwt jwt){
        if(jwt!=null){
            AppUser appUser=  appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            SellerProfile seller = sellerProfileService.getSellerProfile(appUser.getId());
            if(seller!=null){
                return  listingOrderItemRepo.countBySellerIdAndListingOrderOrderStatus(seller.getId(),OrderStatus.CANCELLED);
            }
            return 0L;
        }
        return 0L;
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Long myPurchaseCount(Jwt jwt){
        if(jwt!=null){
            AppUser appUser=  appUserDetailsService.getAppUserByUsername(jwt.getSubject());
            return listingOrderRepo.countByBuyerIdAndOrderStatus(appUser.getId(),OrderStatus.PAID);
        }
        return 0L;
    }
    public ListingOrder getOrderById(Long id){
        return listingOrderRepo.findById(id).orElse(null);
    }
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public ListingOrderItem getRecentSaleBySeller(Long sellerId) {
        return listingOrderItemRepo.findFirstBySellerIdAndInventoryItemStatusOrderByCreatedAtDesc(
                sellerId,
                InventoryStatus.SOLD
        ).orElse(null);
    }
}
