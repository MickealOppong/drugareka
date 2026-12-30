package com.pages.service;


import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.*;
import com.pages.enums.*;
import com.pages.exception.EntityNotFoundException;
import com.pages.exception.InvalidOperationException;
import com.pages.exception.InventoryConflictException;
import com.pages.model.*;
import com.pages.repository.*;
import com.pages.util.UtilService;
import com.stripe.exception.StripeException;
import com.stripe.model.*;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.RefundListParams;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService{

    private final PaymentRepo paymentRepo;
    private final ListingOrderRepo listingOrderRepo;
    private final CartService cartService;
    private final SellerPayoutService sellerPayoutService;
    private final InventoryItemRepo inventoryItemRepo;
    private final ShipmentService shipmentService;
    private final SellerProfileService sellerProfileService;
    private final EmailNotificationService emailNotificationService;
    private final ListingOrderItemRepo listingOrderItemRepo;
    private final SellerShipmentTokenService sellerShipmentTokenService;
    private final MessageSource messageSource;
    private final ServiceChargeService serviceChargeService;
    private final OrderDisputeRepo orderDisputeRepo;
    private final BusinessAuditService businessAuditService;

    private String getMessage(String code) {
        return messageSource.getMessage(
                code,
                null,
                LocaleContextHolder.getLocale()
        );
    }

    @Transactional
    public ResponseDto<String> createPayment(Session session, ListingOrder listingOrder) {

        try {

            Payment payment = Payment.builder()
                    .listingOrder(listingOrder)
                    .status(PaymentStatus.PENDING)
                    .amount(listingOrder.getOrderTotal())
                    .currency("PLN")
                    .providerSessionId(session.getId())
                    .stripePaymentIntentId(session.getPaymentIntent())
                    .orderNumber(listingOrder.getOrderNumber())
                    .provider(PaymentProvider.STRIPE)
                    .build();

            paymentRepo.save(payment);


            // -------------------------------------------------
            // 6. Return client secret
            // -------------------------------------------------

            return ResponseDto.<String>builder()
                    .data(session.getUrl())
                    .message("Checkout session created")
                    .httpStatus(HttpStatus.OK.value())
                    .build();

        } catch (Exception e) {

            log.error("Failed to create checkout session", e);

            return ResponseDto.<String>builder()
                    .data(null)
                    .message("Unable to create checkout session")
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .build();


        }
    }

    public String getSession(Long id){
       return paymentRepo.findByDisputeId(id).map(Payment::getProviderSessionId)
               .orElse(null);
    }

    public void updateSession(Long id,String session){
        paymentRepo.findByDisputeIdForUpdate(id).ifPresent(payment ->{
            payment.setProviderSessionId(session);
            paymentRepo.save(payment);
        });
    }
    @Transactional
    public ResponseDto<String> createReturnShippingPayment(Session session, OrderDispute orderDispute) {

        try {

            Payment payment = Payment.builder()
                    .status(PaymentStatus.PENDING)
                    .amount(BigDecimal.valueOf(session.getAmountTotal())
                            .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP))
                    .currency("PLN")
                    .providerSessionId(session.getId())
                    .stripePaymentIntentId(session.getPaymentIntent())
                    .orderNumber(orderDispute.getOrderNumber())
                    .provider(PaymentProvider.STRIPE)
                    .dispute(orderDispute)
                    .build();

            paymentRepo.save(payment);
            //charge service charge to seller for returned item
            sellerPayoutService.createServiceChargeDueToBuyerReturn(orderDispute.getListingOrderItem());

            // -------------------------------------------------
            // 6. Return client secret
            // -------------------------------------------------

            return ResponseDto.<String>builder()
                    .data(session.getUrl())
                    .message("Checkout session created")
                    .httpStatus(HttpStatus.OK.value())
                    .build();

        } catch (Exception e) {

            log.error("Failed to create checkout session", e);

            return ResponseDto.<String>builder()
                    .data(null)
                    .message("Unable to create checkout session")
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .build();


        }
    }


    @Transactional
    public ResponseDto<String> createPayUPayment(PayUOrderResponse orderResponse, ListingOrder listingOrder) {

        try {

            Payment payment = Payment.builder()
                    .listingOrder(listingOrder)
                    .status(PaymentStatus.PENDING)
                    .amount(listingOrder.getOrderTotal())
                    .currency("PLN")
                    .orderNumber(orderResponse.getExtOrderId())
                    .providerSessionId(orderResponse.getOrderId())
                    .provider(PaymentProvider.PAYU)
                    .build();

            paymentRepo.save(payment);

            // -------------------------------------------------
            // 6. Return client secret
            // -------------------------------------------------

            return ResponseDto.<String>builder()
                    .data(orderResponse.getRedirectUri())
                    .message("Checkout session created")
                    .httpStatus(HttpStatus.OK.value())
                    .build();

        } catch (Exception e) {

            log.error("Failed to create checkout session", e);

            return ResponseDto.<String>builder()
                    .data(null)
                    .message("Unable to create checkout session")
                    .httpStatus(HttpStatus.BAD_REQUEST.value())
                    .build();


        }
    }

    @Transactional
    public void handlePayUCheckoutCompleted(PayUNotification notification) {


        PayUNotificationOrder notificationOrder = notification.getOrder();

        String orderId = notificationOrder.getOrderId();
        String orderNumber = notificationOrder.getExtOrderId();


        if (orderId == null) {
            throw new IllegalStateException("PayU session does not contain orderId");
        }


        ListingOrder order =
                listingOrderRepo
                        .findByOrderNumber(orderNumber)
                        .orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST,"Record doest not exist"));


        Payment payment =
                paymentRepo
                        .findByProviderAndProviderSessionId(PaymentProvider.PAYU,orderId)
                        .orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST,"Record doest not exist"));

        /*
         * Idempotency.
         *
         * Stripe can deliver the same webhook more than once.
         */

        if (payment.getStatus() == PaymentStatus.PAID) {
            return;
        }


        payment.setStatus(PaymentStatus.PAID);
        payment.setPaidAt(Instant.now());
        payment.setProviderSessionId(orderId);

        order.setOrderStatus(OrderStatus.PAID);
        order.setPaidAt(Instant.now());

        order.getItems().forEach(orderItem -> {

            InventoryItem inventory = orderItem.getInventoryItem();

            inventory.setStatus(InventoryStatus.SOLD);

            inventory.setReservedUntil(null);

            inventoryItemRepo.save(inventory);

            orderItem.setOrderItemStatus(OrderItemStatus.PAID);
            listingOrderItemRepo.save(orderItem);
        });

        paymentRepo.save(payment);

        ListingOrder listingOrder=  listingOrderRepo.save(order);

        //seller payout;
        sellerPayoutService.createPayouts(order);

        sellerProfileService.updateSellerTotalSales(order.getItems());

        serviceChargeService.createCharge(listingOrder);
        shipmentService.createShipment(order.getItems());
        cartService.deleteCartById(order.getBuyer().getId());

        //BUYER EMAIL NOTIFICATION
        String buyerName = listingOrder.getBuyerNameSnapshot();
        String buyerEmail = listingOrder.getBuyer().getUsername();

        List<EmailProductItemDto> emailDto =listingOrder.getItems().stream().map(item->{

            return EmailProductItemDto.builder()
                    .amount(item.getSellerPrice())
                    .serviceCharge(item.getServiceCharge())
                    .shippingCost(item.getShippingCost())
                    .sellerName(item.getSellerNameSnapshot())
                    .productName(item.getInventoryItem().getProductCatalog().getName())
                    .build();
        }).toList();

        emailNotificationService.sendBulkOrderConfirmationToBuyer(buyerEmail,buyerName,order.getOrderNumber(),emailDto,order.getOrderTotal());

        //SELLER EMAIL NOTIFICATION

        Map<SellerProfile, List<ListingOrderItem> > itemsGroupedBySeller = listingOrderItemRepo.findByListingOrderId(order.getId()).stream()
                .collect(Collectors.groupingBy(ListingOrderItem::getSeller));

        itemsGroupedBySeller.forEach((key, value) -> {

            List<EmailProductItemDto> dto = value.stream().map(item -> {


                return EmailProductItemDto.builder()
                        .productName(item.getInventoryItem().getProductCatalog().getName())
                        .amount(item.getSellerPrice())
                        .shippingCost(item.getShippingCost())
                        .quantity(1L)
                        .build();
            }).toList();
            String sellerEmail = key.getUser().getUsername();
            String sellerName =key.getUser().getUsername();

            SellerShipmentToken token = UtilService.generateShipmentToken();
            sellerShipmentTokenService.createRecord(key,token,listingOrder);

            emailNotificationService.sendBulkOrderActionToSeller(sellerEmail,sellerName, order.getOrderNumber(),dto,token.getToken());
            //update buyer of product awaiting shipment

        });

    }
    @Transactional
    public PaymentStatus getPaymentStatus(String searchKey){

        return paymentRepo.findByOrderNumber(searchKey)

                .or(() -> paymentRepo.findByProviderSessionId(searchKey))
                .map(Payment::getStatus)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        getMessage("api.errors.payment.error")
                ));
    }

    @Transactional
    public void handleNotification(PayUNotification notification)  {

        PayUNotificationOrder order= notification.getOrder();

        Payment payment = paymentRepo
                .findByProviderAndProviderSessionId(
                        PaymentProvider.PAYU,
                        order.getOrderId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Payment not found: " + order.getOrderId()
                ));

        switch (order.getStatus()) {

            case "PENDING", "WAITING_FOR_CONFIRMATION" -> {
                payment.setStatus(PaymentStatus.PENDING);
            }

            case "COMPLETED" -> {
                handlePayUCheckoutCompleted(notification);
            }

            case "CANCELED" -> {
                if (payment.getStatus() != PaymentStatus.PAID) {
                    payment.setStatus(PaymentStatus.CANCELLED);
                }
            }

            default -> {
                // Ignore unknown status
            }
        }
    }


    @Transactional
    public void  handleCheckoutCompleted(Event event) throws StripeException {

        // 1. Deserialize the Checkout Session
        Object data= event.getDataObjectDeserializer().deserializeUnsafe();

        Session session = (Session) data;
        String purpose = session.getMetadata() == null
                ? null
                : session.getMetadata().get("payment_purpose");

        if (purpose == null) {
            throw new IllegalStateException(
                    "Missing payment_purpose metadata for session: "
                            + session.getId()
            );
        }

        switch (purpose) {
            case "ORDER" -> finalizePaidCheckoutSession(session);

            case "RETURN_SHIPPING" -> handleReturnShippingPayment(session);

            default -> throw new IllegalStateException(
                    "Unknown payment purpose: " + purpose
            );
        }


    }

    /**
     * return shipping session completed
     */
    @Transactional
    public void handleReturnShippingPayment(Session session) throws StripeException {

        if (!"paid".equals(session.getPaymentStatus())) {
            log.info("Checkout is not paid. Session: {}", session.getId());
            return;
        }

        Map<String, String> metadata = session.getMetadata();
        String disputeIdStr = metadata != null ? metadata.get("dispute_id") : null;

        if (disputeIdStr == null || disputeIdStr.isBlank()) {
            throw new IllegalStateException(
                    "Checkout Session does not contain orderId: " + session.getId()
            );
        }

        Long disputeId = Long.valueOf(disputeIdStr);

        String paymentIntentId = session.getPaymentIntent();

        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            throw new IllegalStateException(
                    "Checkout Session has no PaymentIntent: " + session.getId()
            );
        }

        // 1. THIRD-PARTY NETWORK CALL
        PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);

        if (!"succeeded".equals(intent.getStatus())) {
            throw new IllegalStateException(
                    "PaymentIntent is not successful: " + intent.getStatus()
            );
        }

        String chargeId = intent.getLatestCharge();

        try {

            // 2. Find payment
            Payment payment = paymentRepo.findByProviderSessionId(session.getId())
                    .orElse(null);

            if (payment == null || payment.getStatus()==PaymentStatus.PAID) {
                log.info(
                        "Checkout session {} finalization skipped because order #{} was already fulfilled by a concurrent webhook thread.",
                        session.getId(), disputeId
                );
                return;
            }

            // 3. Update payment
            PaymentStatus previousStatus = payment.getStatus();
            payment.setStatus(PaymentStatus.PAID);
            payment.setStripeChargeId(chargeId);
            payment.setStripePaymentIntentId(intent.getId());

            paymentRepo.save(payment);

            // 4. Audit confirmed return-shipping payment
                businessAuditService.record(
                        new AuditEventCommand(
                                "PAYMENT",
                                payment.getId().toString(),
                                "PAYMENT_COMPLETED",
                                previousStatus.name(),
                                PaymentStatus.PAID.name(),
                                AuditSource.WEBHOOK,
                                "Stripe return-shipping payment completed successfully",
                                Map.of(
                                        "orderNumber", payment.getOrderNumber(),
                                        "disputeId", disputeId,
                                        "paymentPurpose", "RETURN_SHIPPING",
                                        "stripeSessionId", session.getId(),
                                        "paymentIntentId", intent.getId(),
                                        "chargeId", chargeId,
                                        "amount", payment.getAmount(),
                                        "currency", payment.getCurrency()
                                ),
                                payment.getOrderNumber(),
                                "STRIPE",
                                session.getId()
                        ),
                        new AuditActor("STRIPE", "PAYMENT_PROVIDER")
                );


            // Update dispute to approved by seller for return
            OrderDispute orderDispute = orderDisputeRepo.findByIdForUpdate(disputeId)
                    .orElseThrow(() -> new IllegalStateException("No return initiated"));

            if (orderDispute.getDisputeStatus() == DisputeStatus.AWAITING_RETURN_PAYMENT) {
                orderDispute.setDisputeStatus(DisputeStatus.APPROVED);
                orderDisputeRepo.save(orderDispute);
            }

            // 5. Downstream workflows
            shipmentService.createReturnShipment(orderDispute);
            sellerPayoutService.updateStatus(orderDispute,AuditSource.API, new AuditActor("SYSTEM", "SYSTEM"));

            log.info("Payment finalized successfully for order {}", payment.getOrderNumber());

        } catch (InventoryConflictException e) {

            log.error(
                    "CRITICAL CONFLICT DETECTED: Order #{} was paid, Launching auto-refund.",
                    disputeId
            );

            RefundCreateParams refundParams = RefundCreateParams.builder()
                    .setCharge(chargeId)
                    .setReason(RefundCreateParams.Reason.DUPLICATE)
                    .build();

            Refund.create(refundParams);

            this.markOrderAsConflictRefundedTx(session.getId(), disputeId);
        }
    }

    /**
     * checkout charge event handler
     * @param event
     */
   @org.springframework.transaction.annotation.Transactional
   public void handleChargeSucceeded(Event event) {
       try {
           Charge charge = (Charge) event.getDataObjectDeserializer().deserializeUnsafe();

           String purpose = charge.getMetadata() == null
                   ? null
                   : charge.getMetadata().get("payment_purpose");

           if (purpose == null) {
               throw new IllegalStateException(
                       "Missing payment_purpose metadata for session: "
                               + charge.getId()
               );
           }

           if (purpose.equals("ORDER")) {

               String orderNumber = charge.getTransferGroup();

               if (orderNumber == null || orderNumber.isBlank()) {
                   throw new IllegalStateException(
                           "Charge has no transfer group (orderNumber): " + charge.getId()
                   );
               }

               Payment payment = paymentRepo.findByOrderNumber(orderNumber)
                       .orElseThrow(() -> new EntityNotFoundException(
                               "Payment tracking entry missing for order: " + orderNumber
                       ));

               // Idempotency early check
               if (payment.getStatus() == PaymentStatus.PAID) {
                   log.info(
                           "Charge {} event skipped because payment row is already marked as PAID.",
                           charge.getId()
                   );
                   return;
               }

               // Database finalization worker
               ListingOrder finalizedOrder = this.executeFinalizationTx(
                       payment.getProviderSessionId(),
                       payment.getListingOrder().getId(),
                       charge.getPaymentIntent(),
                       charge.getId()
               );

               if (finalizedOrder != null) {
                   shipmentService.createShipment(finalizedOrder.getItems());
                   serviceChargeService.createCharge(finalizedOrder);
                   sellerPayoutService.createPayouts(finalizedOrder);
                   sellerProfileService.updateSellerTotalSales(finalizedOrder.getItems());
                   cartService.deleteCartById(finalizedOrder.getBuyer().getId());
                   sendNotifications(finalizedOrder);

                   log.info(
                           "Payment finalized successfully via charge.succeeded wrapper for order #{}",
                           finalizedOrder.getOrderNumber()
                   );
               }
           }

           if (purpose.equals("RETURN_SHIPPING")) {

               Long disputeId = Long.valueOf(
                       charge.getMetadata().get("dispute_id")
               );

               Payment payment = paymentRepo.findByDisputeIdForUpdate(disputeId)
                       .orElse(null);

               if (payment != null && payment.getStatus() != PaymentStatus.PAID) {

                   PaymentStatus previousStatus = payment.getStatus();

                   payment.setStatus(PaymentStatus.PAID);
                   payment.setStripeChargeId(charge.getId());
                   payment.setStripePaymentIntentId(charge.getPaymentIntent());

                   paymentRepo.save(payment);

                   // Audit confirmed return-shipping payment
                   businessAuditService.record(
                           new AuditEventCommand(
                                   "PAYMENT",
                                   payment.getId().toString(),
                                   "PAYMENT_COMPLETED",
                                   previousStatus.name(),
                                   PaymentStatus.PAID.name(),
                                   AuditSource.WEBHOOK,
                                   "Stripe return-shipping payment completed successfully",
                                   Map.of(
                                           "orderNumber", payment.getOrderNumber(),
                                           "disputeId", disputeId,
                                           "paymentPurpose", "RETURN_SHIPPING",
                                           "stripeSessionId", payment.getProviderSessionId(),
                                           "paymentIntentId", charge.getPaymentIntent(),
                                           "chargeId", charge.getId(),
                                           "amount", payment.getAmount(),
                                           "currency", payment.getCurrency()
                                   ),
                                   payment.getOrderNumber(),
                                   "STRIPE",
                                   payment.getProviderSessionId()
                           ),
                           new AuditActor("STRIPE", "PAYMENT_PROVIDER")
                   );
               }

               // Update dispute to approved by seller for return
               OrderDispute orderDispute = orderDisputeRepo.findByIdForUpdate(disputeId)
                       .orElseThrow(() -> new IllegalStateException(
                               "No return initiated is not successful: "
                       ));

               if (orderDispute.getDisputeStatus() == DisputeStatus.AWAITING_RETURN_PAYMENT) {
                   orderDispute.setDisputeStatus(DisputeStatus.APPROVED);
                   orderDisputeRepo.save(orderDispute);

                   sellerPayoutService.updateStatus(orderDispute,AuditSource.API, new AuditActor("SYSTEM", "SYSTEM"));

                   // Create shipment
                   shipmentService.createReturnShipment(orderDispute);
               }
           }

       } catch (Exception e) {
           log.error(
                   "Stripe webhook processing failed for charge.succeeded: {}",
                   e.getMessage(),
                   e
           );

           throw new IllegalStateException(
                   "Failed to process charge.succeeded event " + event.getId(),
                   e
           );
       }
   }


    private void sendNotifications(ListingOrder listingOrder){
        String buyerName = listingOrder.getBuyerNameSnapshot();
        String buyerEmail = listingOrder.getBuyer().getUsername();

        List<EmailProductItemDto> buyerEmailItems =
                listingOrder.getItems().stream()
                        .map(item -> EmailProductItemDto.builder()
                                .amount(item.getSellerPrice())
                                .shippingCost(item.getShippingCost())
                                .serviceCharge(item.getServiceCharge())
                                .quantity(1L)
                                .sellerName(item.getSellerNameSnapshot())
                                .productName(
                                        item.getInventoryItem()
                                                .getProductCatalog()
                                                .getName()
                                )
                                .build())
                        .toList();

        emailNotificationService.sendBulkOrderConfirmationToBuyer(
                buyerEmail,
                buyerName,
                listingOrder.getOrderNumber(),
                buyerEmailItems,
                listingOrder.getOrderTotal()
        );

        // 13. Group order items by seller
        Map<SellerProfile, List<ListingOrderItem>> itemsGroupedBySeller =
                listingOrderItemRepo.findByListingOrderId(listingOrder.getId())
                        .stream()
                        .collect(Collectors.groupingBy(
                                ListingOrderItem::getSeller
                        ));

        // 14. Send seller notifications and shipment tokens
        itemsGroupedBySeller.forEach((seller, items) -> {

            List<EmailProductItemDto> sellerEmailItems =
                    items.stream()
                            .map(item -> EmailProductItemDto.builder()
                                    .productName(
                                            item.getInventoryItem()
                                                    .getProductCatalog()
                                                    .getName()
                                    )
                                    .amount(item.getSellerPrice())
                                    .shippingCost(item.getShippingCost())
                                    .serviceCharge(item.getServiceCharge())
                                    .quantity(1L)
                                    .build())
                            .toList();

            String sellerEmail = seller.getUser().getUsername();
            String sellerName = seller.getUser().getUsername();

            SellerShipmentToken token =
                    UtilService.generateShipmentToken();

            sellerShipmentTokenService.createRecord(
                    seller,
                    token,
                    listingOrder
            );

            if(listingOrder.getShippingMethod().equalsIgnoreCase("personal_pickup")){
                emailNotificationService.sendBulkOrderActionToSellerForPersonalCollection(
                        sellerEmail,
                        sellerName,
                        listingOrder.getOrderNumber(),
                        sellerEmailItems,
                        token.getToken()
                );
            }else {
                emailNotificationService.sendBulkOrderActionToSeller(
                        sellerEmail,
                        sellerName,
                        listingOrder.getOrderNumber(),
                        sellerEmailItems,
                        token.getToken()
                );
            }

        });

    }

    @Transactional
    public void   createRefund(ListingOrderItem order) {

        List<Payment> payments=paymentRepo.findByListingOrderId(order.getListingOrder().getId());

        double netTotal = payments.stream()
                .filter(record -> record.getStatus().equals(PaymentStatus.PAID)
                        || record.getStatus().equals(PaymentStatus.AWAITING_REFUND))
                .mapToDouble(record->record.getAmount().doubleValue()).sum();

        if (netTotal <= 0.01) {
            log.warn("Double-Refund Prevention: Order has already been fully refunded (Net Balance: {} PLN).", netTotal);
            throw new InvalidOperationException("Cannot refund below zero.");
        }
        Payment originalPayment = paymentRepo.findByListingOrderIdAndStatus(order.getListingOrder().getId(),PaymentStatus.PAID)
                .orElse(null);

        if(originalPayment==null){
            throw new EntityNotFoundException("Payment record does not exist for refund");
        }
        try {

            Payment refund = Payment.builder()
                    .listingOrder(order.getListingOrder())
                    .status(PaymentStatus.AWAITING_REFUND)
                    .amount(order.getSellerPrice().negate())
                    .provider(originalPayment.getProvider())
                    .currency(originalPayment.getCurrency())
                    .providerSessionId(originalPayment.getProviderSessionId())
                    .stripePaymentIntentId(originalPayment.getStripePaymentIntentId())
                    .build();

            paymentRepo.save(refund);
            // Audit refund request
            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            refund.getId().toString(),
                            "REFUND_REQUESTED",
                            null,
                            PaymentStatus.AWAITING_REFUND.name(),
                            AuditSource.API,
                            "Refund requested for order item",
                            Map.of(
                                    "orderNumber", refund.getOrderNumber() != null
                                            ? refund.getOrderNumber()
                                            : order.getListingOrder().getOrderNumber(),
                                    "orderItemId", order.getId(),
                                    "originalPaymentId", originalPayment.getId(),
                                    "amount", refund.getAmount(),
                                    "currency", refund.getCurrency(),
                                    "provider", refund.getProvider().name()
                            ),
                            refund.getOrderNumber(),
                            null,
                            null
                    )
            );

        } catch (Exception e) {

            log.error("Failed to create refund", e);
            throw new InvalidOperationException("Failed to create refund");
        }
    }


    @Transactional
    public void handleRefundCreated(Event event) {
        handleIndividualRefundEvent(event, "refund.created");
    }

    @Transactional
    public void handleRefundUpdated(Event event) {
        handleIndividualRefundEvent(event, "refund.updated");
    }

    @Transactional
    private void handleIndividualRefundEvent(Event event, String eventType) {

        log.info("Processing Stripe event: id={}, type={}",
                event.getId(), eventType);
        try {
            var deserializer = event.getDataObjectDeserializer();
            Refund refund;

            if (deserializer.getObject().isPresent()
                    && deserializer.getObject().get() instanceof Refund parsedRefund) {

                refund = parsedRefund;

            } else {
                refund = (Refund) event.getDataObjectDeserializer().deserializeUnsafe();
            }

            if (refund == null || refund.getId() == null) {
                throw new IllegalArgumentException(
                        "Stripe Refund payload is missing its ID."
                );
            }

            log.info("Stripe Refund: id={}, status={}, amount={}, paymentIntent={}",
                    refund.getId(),
                    refund.getStatus(),
                    refund.getAmount(),
                    refund.getPaymentIntent());

            // A refund can be pending when refund.created is received.
            if (!"succeeded".equalsIgnoreCase(refund.getStatus())) {
                log.info("Refund {} is not successful yet. Current status={}",
                        refund.getId(), refund.getStatus());
                return;
            }

            Map<String, String> metadata = refund.getMetadata();
            String ledgerId = metadata == null
                    ? null
                    : metadata.get("payment_ledger_id");


            Payment ledgerOptional=null;

            if (ledgerId != null && !ledgerId.isBlank()) {
                ledgerOptional = paymentRepo.findById(Long.valueOf(ledgerId)).orElse(null);
            }

            if (ledgerOptional==null) {
                log.error(
                        "No refund ledger found for Stripe Refund ID {}. Metadata ledger ID={}",
                        refund.getId(), ledgerId
                );

                throw new IllegalStateException(
                        "Refund ledger not found for Stripe Refund ID " + refund.getId()
                );

            }

            Payment ledger = ledgerOptional;

            // Protect against duplicate webhook delivery.
            if (ledger.getStatus() == PaymentStatus.REFUNDED) {
                log.info("Refund ledger {} is already REFUNDED.", ledger.getId());
                return;
            }

            // Capture the actual previous status for audit history.
            PaymentStatus previousStatus = ledger.getStatus();

            // Persist the Stripe Refund ID for future reconciliation.
            ledger.setStripeRefundId(refund.getId());
            ledger.setStatus(PaymentStatus.REFUNDED);

            paymentRepo.save(ledger);// Record the confirmed refund in the business audit history.
            Map<String, Object> auditMetadata = new HashMap<>();
            auditMetadata.put("stripeRefundId", refund.getId());
            auditMetadata.put("stripeEventId", event.getId());
            auditMetadata.put("stripeEventType", eventType);
            auditMetadata.put("paymentIntentId", refund.getPaymentIntent());
            auditMetadata.put("refundAmountMinorUnits", refund.getAmount());
            auditMetadata.put("refundCurrency", refund.getCurrency());
            auditMetadata.put("orderNumber", ledger.getOrderNumber());

            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            ledger.getId().toString(),
                            "REFUND_COMPLETED",
                            previousStatus != null ? previousStatus.name() : null,
                            PaymentStatus.REFUNDED.name(),
                            AuditSource.WEBHOOK,
                            "Stripe refund completed successfully",
                            auditMetadata,
                            ledger.getOrderNumber(),
                            "STRIPE",
                            refund.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );


            log.info(
                    "Refund ledger {} marked REFUNDED. Stripe Refund ID={}, amount={} minor units.",
                    ledger.getId(), refund.getId(), refund.getAmount()
            );

        } catch (NumberFormatException e) {
            log.error("Invalid payment_ledger_id in Stripe Refund metadata. Event ID={}",
                    event.getId(), e);

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Invalid refund ledger metadata",
                    e
            );

        } catch (Exception e) {
            log.error("Failed to process Stripe {} event. Event ID={}",
                    eventType, event.getId(), e);

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Stripe refund event processing failed",
                    e
            );
        }


    }

    @Transactional
    public void handleChargeRefunded(Event event) {

        log.info("Processing Stripe charge.refunded: eventId={}", event.getId());

        try {
            var deserializer = event.getDataObjectDeserializer();
            Charge charge;

            if (deserializer.getObject().isPresent()
                    && deserializer.getObject().get() instanceof Charge parsedCharge) {

                charge = parsedCharge;

            } else {
                charge = (Charge) event.getDataObjectDeserializer().deserializeUnsafe();
            }

            if (charge == null || charge.getId() == null) {
                throw new IllegalArgumentException(
                        "Stripe Charge payload is missing its ID."
                );
            }

            long originalAmount = charge.getAmount() == null
                    ? 0L : charge.getAmount();

            long totalRefunded = charge.getAmountRefunded() == null
                    ? 0L : charge.getAmountRefunded();

            boolean fullyRefunded =
                    Boolean.TRUE.equals(charge.getRefunded())
                            || (originalAmount > 0 && totalRefunded >= originalAmount);

            long remainingAmount = Math.max(0L, originalAmount - totalRefunded);

            log.info(
                    "Stripe refund reconciliation: chargeId={}, paymentIntent={}, " +
                            "originalAmount={}, totalRefunded={}, remainingAmount={}, fullyRefunded={}",
                    charge.getId(),
                    charge.getPaymentIntent(),
                    originalAmount,
                    totalRefunded,
                    remainingAmount,
                    fullyRefunded
            );

            // Reconciliation only.
            // Do not modify the original Payment status.
            // Individual refund ledger records are updated by refund.created/refund.updated.

        } catch (Exception e) {
            log.error(
                    "Stripe charge.refunded reconciliation failed. Event ID={}",
                    event.getId(),
                    e
            );

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Stripe refund reconciliation failed",
                    e
            );
        }
    }

    @Transactional
    public void createTotalRefund(ListingOrder order) {

        if (order == null) {
            return;
        }

        List<Payment> payments = paymentRepo.findByListingOrderId(order.getId());

        // Calculate current net balance in your database
        BigDecimal netTotal = payments.stream()
                .filter(record -> record.getStatus().equals(PaymentStatus.PAID)
                        || record.getStatus().equals(PaymentStatus.AWAITING_REFUND)
                ||record.getStatus().equals(PaymentStatus.PENDING))
                .map(Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (netTotal.compareTo(new BigDecimal("0.01")) <= 0) {
            log.warn("Double-Refund Prevention: Order {} already fully refunded (Balance: {} PLN).", order.getId(), netTotal);
            throw new InvalidOperationException("Cannot refund below zero.");
        }

        Payment originalPayment = paymentRepo.findByListingOrderIdAndStatus(order.getId(), PaymentStatus.PAID)
                .orElseThrow(() -> new EntityNotFoundException("Payment record does not exist for refund"));

        try {
            // 1. Create a local accounting record matching the exact remaining net balance
            Payment refundRecord = Payment.builder()
                    .listingOrder(order)
                    .status(PaymentStatus.AWAITING_REFUND)
                    .amount(netTotal.negate()) // Refund exactly what's left
                    .provider(originalPayment.getProvider())
                    .currency(originalPayment.getCurrency())
                    .orderNumber(originalPayment.getOrderNumber())
                    .providerSessionId(originalPayment.getProviderSessionId())
                    .stripePaymentIntentId(originalPayment.getStripePaymentIntentId())
                    .build();

            paymentRepo.save(refundRecord);

            // 2. Record the refund request in the business audit history
            Map<String, Object> auditMetadata = new HashMap<>();
            auditMetadata.put("orderNumber", order.getOrderNumber());
            auditMetadata.put("originalPaymentId", originalPayment.getId());
            auditMetadata.put("refundAmount", refundRecord.getAmount());
            auditMetadata.put("currency", refundRecord.getCurrency());
            auditMetadata.put("provider", refundRecord.getProvider().toString());
            auditMetadata.put("paymentIntentId", refundRecord.getStripePaymentIntentId());

            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            refundRecord.getId().toString(),
                            "REFUND_REQUESTED",
                            null,
                            PaymentStatus.AWAITING_REFUND.name(),
                            AuditSource.API,
                            "Full order refund requested",
                            auditMetadata,
                            order.getOrderNumber(),
                            null,
                            null
                    )
            );

        } catch (Exception e) {
            log.error("Failed to create refund for order {}", order.getId(), e);
            throw new InvalidOperationException("Failed to complete refund processing.");
        }
    }


    @Transactional
    public void createDoublePaymentRefund(ListingOrder order) {

        if (order == null) {
            return;
        }

        List<Payment> payments = paymentRepo.findByListingOrderId(order.getId());

        // Calculate current net balance in your database
        BigDecimal netTotal = payments.stream()
                .filter(record -> record.getStatus().equals(PaymentStatus.PAID)
                        || record.getStatus().equals(PaymentStatus.AWAITING_REFUND)
                        || record.getStatus().equals(PaymentStatus.PENDING))
                .map(Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (netTotal.compareTo(new BigDecimal("0.01")) <= 0) {
            log.warn("Double-Refund Prevention: Order {} already fully refunded (Balance: {} PLN).",
                    order.getId(), netTotal);
            throw new InvalidOperationException("Cannot refund below zero.");
        }

        try {
            // 1. Create a local accounting record matching the exact remaining net balance
            Payment refundRecord = Payment.builder()
                    .listingOrder(order)
                    .status(PaymentStatus.AWAITING_REFUND)
                    .amount(netTotal.negate()) // Refund exactly what's left
                    .provider(payments.get(0).getProvider())
                    .currency(payments.get(0).getCurrency())
                    .orderNumber(payments.get(0).getOrderNumber())
                    .providerSessionId(payments.get(0).getProviderSessionId())
                    .stripePaymentIntentId(payments.get(0).getStripePaymentIntentId())
                    .build();

            paymentRepo.save(refundRecord);

            // 2. Record the refund request in the business audit history
            Map<String, Object> auditMetadata = new HashMap<>();
            auditMetadata.put("orderNumber", order.getOrderNumber());
            auditMetadata.put("originalPaymentId", payments.get(0).getId());
            auditMetadata.put("refundAmount", refundRecord.getAmount());
            auditMetadata.put("currency", refundRecord.getCurrency());
            auditMetadata.put("provider", refundRecord.getProvider().toString());
            auditMetadata.put("paymentIntentId", refundRecord.getStripePaymentIntentId());

            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            refundRecord.getId().toString(),
                            "REFUND_REQUESTED",
                            null,
                            PaymentStatus.AWAITING_REFUND.name(),
                            AuditSource.API,
                            "Double payment refund requested",
                            auditMetadata,
                            order.getOrderNumber(),
                            null,
                            null
                    )
            );

        } catch (Exception e) {
            log.error("Failed to create refund for order {}", order.getId(), e);
            throw new InvalidOperationException("Failed to complete refund processing.");
        }
    }


    private long getRemainingRefundableAmount(String chargeId)
            throws StripeException {

        Charge charge = Charge.retrieve(chargeId);

        long chargeAmount = charge.getAmount();
        long amountRefunded = charge.getAmountRefunded();

        return chargeAmount - amountRefunded;
    }

    @Transactional
    public void reconcileRefundToStripeLedge(){
        // Fetch rows using FOR UPDATE to prevent multiple nodes from selecting the same queue items
        List<Payment> payments = paymentRepo.findByStatusAndProviderAndCreatedAtBeforeForUpdate(
                PaymentStatus.AWAITING_REFUND,
                PaymentProvider.STRIPE,
                Instant.now()
        );

        for (Payment refund : payments) {
            try {
                Payment originalPayment = paymentRepo.findByListingOrderIdAndStatus(refund.getListingOrder().getId(),PaymentStatus.PAID).orElse(null);

                // Execute each individual refund inside its own isolated database transaction

                if(originalPayment!=null){
                    reconcileRefundsForLedger(originalPayment.getStripeChargeId());
                }
            } catch (Exception e) {
                // Capture the error safely. The loop will advance to the next payment row cleanly.
                log.error("Queue Processor: Skipping payment id {} due to processing failure.", refund.getId(), e);
            }
        }

    }

    @Transactional
    private void reconcileRefundsForLedger(String chargeId)
            throws StripeException {

        RefundListParams params = RefundListParams.builder()
                .setCharge(chargeId)
                .setLimit(100L)
                .build();

        RefundCollection result = Refund.list(params);

        while (true) {
            for (Refund stripeRefund : result.getData()) {

                String ledgerId = stripeRefund.getMetadata() == null
                        ? null
                        : stripeRefund.getMetadata()
                        .get("payment_ledger_id");

                if (ledgerId == null) {
                    continue;
                }

               paymentRepo.findByIdForUpdate(Long.valueOf(ledgerId))
                        .ifPresent(ledger -> {
                            if ("succeeded".equals(stripeRefund.getStatus()) && !ledger.getStatus().equals(PaymentStatus.REFUNDED)) {
                                // Update the associated refund record,
                                ledger.setStatus(PaymentStatus.REFUNDED);
                                ledger.setStripeRefundId(stripeRefund.getId());
                                paymentRepo.save(ledger);
                            }
                        });
            }

            if (!Boolean.TRUE.equals(result.getHasMore())
                    || result.getData().isEmpty()) {
                break;
            }

            String lastRefundId = result.getData()
                    .get(result.getData().size() - 1)
                    .getId();

            params = RefundListParams.builder()
                    .setCharge(chargeId)
                    .setLimit(100L)
                    .setStartingAfter(lastRefundId)
                    .build();

            result = Refund.list(params);
        }
    }

    public void processSingleIsolatedRefund(Payment refund)
            throws StripeException {

        try {

            long amountInGrosze = refund.getAmount()
                    .abs()
                    .setScale(2, RoundingMode.HALF_UP)
                    .movePointRight(2)
                    .longValueExact();

            Map<String, String> metadata = new HashMap<>();
            metadata.put("payment_ledger_id", String.valueOf(refund.getId()));


            RefundCreateParams refundParams = RefundCreateParams.builder()
                    .setPaymentIntent(refund.getStripePaymentIntentId())
                    .setReason(RefundCreateParams.Reason.FRAUDULENT)
                    .setAmount(amountInGrosze)
                    .setMetadata(metadata)
                    .putMetadata("payment_ledger_id", String.valueOf(refund.getId()))
                    .build();

            Refund stripeRefund = Refund.create(refundParams);

            // Record that Stripe accepted the refund request.
            Map<String, Object> auditMetadata = new HashMap<>();
            auditMetadata.put("stripeRefundId", stripeRefund.getId());
            auditMetadata.put("paymentIntentId", refund.getStripePaymentIntentId());
            auditMetadata.put("refundAmountMinorUnits", amountInGrosze);
            auditMetadata.put("currency", refund.getCurrency());
            auditMetadata.put("orderNumber", refund.getOrderNumber());

            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            refund.getId().toString(),
                            "REFUND_SUBMITTED",
                            PaymentStatus.AWAITING_REFUND.name(),
                            PaymentStatus.AWAITING_REFUND.name(),
                            AuditSource.API,
                            "Refund submitted successfully to Stripe",
                            auditMetadata,
                            refund.getOrderNumber(),
                            "STRIPE",
                            stripeRefund.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );

            log.info(
                    "Stripe refund created: {} grosze, Payment ID: {}, Stripe Refund ID: {}",
                    amountInGrosze,
                    refund.getId(),
                    stripeRefund.getId()
            );



        } catch (StripeException e) {
            log.error(
                    "Stripe refund failed for Payment ID: {}",
                    refund.getId(),
                    e
            );

        }
    }

    @Transactional
    public void executeStripeRefund() {

        // Fetch rows using FOR UPDATE to prevent multiple nodes from selecting the same queue items
        List<Payment> payments = paymentRepo.findByStatusAndProviderAndCreatedAtBeforeForUpdate(
                PaymentStatus.AWAITING_REFUND,
                PaymentProvider.STRIPE,
                Instant.now()
        );

        for (Payment refund : payments) {


            try {

                Payment originalPayment = paymentRepo.findByListingOrderIdAndStatus(refund.getListingOrder().getId(),PaymentStatus.PAID).orElse(null);
                long remaining =0L;
                if(originalPayment!=null){
                   remaining = getRemainingRefundableAmount(originalPayment.getStripeChargeId());
                   log.info("Balance {}",remaining);
                }

                long requested = refund.getAmount().negate()
                        .movePointRight(2)
                        .longValueExact();

                if (requested <= 0 || requested > remaining) {
                   log.info("Refund amount :{} exceeds the remaining refundable amount. performing reconciliation to Stripe balance for :{}",requested,refund.getId());
                    reconcileRefundToStripeLedge();
                    continue;
                }
                // Execute each individual refund inside its own isolated database transaction
                processSingleIsolatedRefund(refund);
            } catch (Exception e) {
                // Capture the error safely. The loop will advance to the next payment row cleanly.
                log.error("Queue Processor: Skipping payment id {} due to processing failure.", refund.getId(), e);
            }
        }
        }




    private void createTotalRefund(ListingOrder order, String chargeId) {

        try {
            RefundCreateParams params = RefundCreateParams.builder()
                    .setCharge(chargeId)
                    .setReason(RefundCreateParams.Reason.DUPLICATE)
                    .putMetadata("orderNumber", order.getOrderNumber())
                    .putMetadata("reason", "DUPLICATE_PAYMENT_INVENTORY_ALREADY_SOLD")
                    .build();

            RequestOptions options = RequestOptions.builder()
                    .setIdempotencyKey("duplicate-payment-refund-" + order.getId())
                    .build();

            Refund refund = Refund.create(params, options);

            // Record the Stripe refund submission in the business audit history.
            Map<String, Object> auditMetadata = new HashMap<>();
            auditMetadata.put("stripeRefundId", refund.getId());
            auditMetadata.put("chargeId", chargeId);
            auditMetadata.put("stripeRefundStatus", refund.getStatus());
            auditMetadata.put("reason", "DUPLICATE_PAYMENT_INVENTORY_ALREADY_SOLD");
            auditMetadata.put("orderNumber", order.getOrderNumber());
            auditMetadata.put("refundAmountMinorUnits", refund.getAmount());
            auditMetadata.put("currency", refund.getCurrency());

            businessAuditService.record(
                    new AuditEventCommand(
                            "ORDER",
                            order.getId().toString(),
                            "REFUND_SUBMITTED",
                            null,
                            refund.getStatus(),
                            AuditSource.WEBHOOK,
                            "Duplicate payment refund submitted to Stripe because inventory was already sold",
                            auditMetadata,
                            order.getOrderNumber(),
                            "STRIPE",
                            refund.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );

            log.info(
                    "Stripe refund initiated. Order: {}, Refund ID: {}, Status: {}",
                    order.getOrderNumber(),
                    refund.getId(),
                    refund.getStatus()
            );

        } catch (StripeException e) {
            log.error(
                    "Failed to refund duplicate payment for order {}",
                    order.getOrderNumber(),
                    e
            );

            throw new RuntimeException("Unable to refund duplicate payment", e);
        }
    }





    public void finalizePaidCheckoutSession(Session session) throws StripeException {

        if (!"paid".equals(session.getPaymentStatus())) {
            log.info("Checkout is not paid. Session: {}", session.getId());
            return;
        }

        Map<String, String> metadata = session.getMetadata();
        String orderIdStr = metadata != null ? metadata.get("order_id") : null;

        if (orderIdStr == null || orderIdStr.isBlank()) {
            throw new IllegalStateException(
                    "Checkout Session does not contain orderId: " + session.getId());
        }

        Long orderId = Long.valueOf(orderIdStr);

        String paymentIntentId = session.getPaymentIntent();

        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            throw new IllegalStateException(
                    "Checkout Session has no PaymentIntent: " + session.getId());
        }

        // 1. THIRD-PARTY NETWORK CALL: Performed outside database connections
        PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);

        if (!"succeeded".equals(intent.getStatus())) {
            throw new IllegalStateException(
                    "PaymentIntent is not successful: " + intent.getStatus());
        }

        String chargeId = intent.getLatestCharge();

        try {
            // 2. TRANSACTION BOUNDARY: Call the database isolation worker
            ListingOrder finalizedOrder = this.executeFinalizationTx(
                    session.getId(),
                    orderId,
                    paymentIntentId,
                    chargeId
            );

            // 3. IDEMPOTENCY HANDLING
            if (finalizedOrder == null) {
                log.info(
                        "Checkout session {} finalization skipped because order #{} was already fulfilled by a concurrent webhook thread.",
                        session.getId(), orderId);
                return;
            }

            // 4. POST-COMMIT WORKFLOWS
            shipmentService.createShipment(finalizedOrder.getItems());
            serviceChargeService.createCharge(finalizedOrder);
            sellerPayoutService.createPayouts(finalizedOrder);
            sellerProfileService.updateSellerTotalSales(finalizedOrder.getItems());
            cartService.deleteCartById(finalizedOrder.getBuyer().getId());
            sendNotifications(finalizedOrder);

            log.info("Payment finalized successfully for order {}",
                    finalizedOrder.getOrderNumber());

        } catch (InventoryConflictException e) {

            log.error(
                    "CRITICAL CONFLICT DETECTED: Order #{} was paid, but items are already SOLD. Launching auto-refund.",
                    orderId);

            RefundCreateParams refundParams = RefundCreateParams.builder()
                    .setCharge(chargeId)
                    .setReason(RefundCreateParams.Reason.DUPLICATE)
                    .build();

            Refund stripeRefund = Refund.create(refundParams);

            // 5. AUDIT: Record the automatic refund submission.
            Map<String, Object> auditMetadata = new HashMap<>();
            auditMetadata.put("stripeRefundId", stripeRefund.getId());
            auditMetadata.put("chargeId", chargeId);
            auditMetadata.put("paymentIntentId", paymentIntentId);
            auditMetadata.put("stripeSessionId", session.getId());
            auditMetadata.put("stripeRefundStatus", stripeRefund.getStatus());
            auditMetadata.put("refundAmountMinorUnits", stripeRefund.getAmount());
            auditMetadata.put("currency", stripeRefund.getCurrency());
            auditMetadata.put("reason", "DUPLICATE_PAYMENT_INVENTORY_ALREADY_SOLD");
            auditMetadata.put("orderNumber", session.getMetadata() != null
                    ? session.getMetadata().get("order_number")
                    : null);

            businessAuditService.record(
                    new AuditEventCommand(
                            "ORDER",
                            orderId.toString(),
                            "REFUND_SUBMITTED",
                            null,
                            stripeRefund.getStatus(),
                            AuditSource.WEBHOOK,
                            "Automatic refund submitted because inventory was already sold",
                            auditMetadata,
                            session.getId(),
                            "STRIPE",
                            stripeRefund.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );

            // 6. Update local order/payment state
            this.markOrderAsConflictRefundedTx(session.getId(), orderId);
        }
    }



    protected ListingOrder executeFinalizationTx(String sessionId, Long orderId, String paymentIntentId, String chargeId) {

        // 1. Lock and validate Payment row to prevent concurrent webhook execution collisions
        Payment payment = paymentRepo.findByProviderSessionIdForUpdate(sessionId)
                .orElseThrow(() -> new IllegalStateException("Payment not found for session: " + sessionId));

        if (payment.getStatus() == PaymentStatus.PAID) {
            log.info("Payment already finalized for session {}", sessionId);
            return null;
        }

        // 2. Lock and validate Order row
        ListingOrder order = listingOrderRepo.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));

        if (order.getOrderStatus() == OrderStatus.PAID) {
            log.info("Order {} is already paid", orderId);
            return null;
        }

        // 3. CRITICAL: Validate that the physical inventory items haven't been sold yet
        for (ListingOrderItem item : order.getItems()) {
            InventoryItem inventory = item.getInventoryItem();

            // Fetch and lock the raw inventory row directly from the database to ensure we aren't reading dirty cache data
            InventoryItem lockedInventory = inventoryItemRepo.findByIdForUpdate(inventory.getId())
                    .orElseThrow(() -> new IllegalStateException("Inventory item missing: " + inventory.getId()));

            if (lockedInventory.getStatus() == InventoryStatus.SOLD) {
                // Throw a custom runtime exception to explicitly force a database rollback
                throw new InventoryConflictException("Item " + lockedInventory.getId() + " is already SOLD. Forcing transaction rollback.");
            }

            // Update locked item fields securely
            lockedInventory.setStatus(InventoryStatus.SOLD);
            lockedInventory.setReservedUntil(null);
            lockedInventory.setReservedBy(null);
            inventoryItemRepo.save(lockedInventory);

            item.setOrderItemStatus(OrderItemStatus.PAID);
            listingOrderItemRepo.save(item);
        }

        // 4. Update core order transaction headers
        Instant paidAt = Instant.now();
        payment.setStatus(PaymentStatus.PAID);
        payment.setPaidAt(paidAt);
        payment.setStripePaymentIntentId(paymentIntentId);
        payment.setStripeChargeId(chargeId);
        paymentRepo.save(payment);

        // 5. Record confirmed Stripe payment completion
        businessAuditService.record(
                new AuditEventCommand(
                        "PAYMENT",
                        payment.getId().toString(),
                        "PAYMENT_COMPLETED",
                        PaymentStatus.PENDING.name(),
                        PaymentStatus.PAID.name(),
                        AuditSource.WEBHOOK,
                        "Stripe payment completed successfully",
                        Map.of(
                                "orderNumber", payment.getOrderNumber(),
                                "stripeSessionId", sessionId,
                                "paymentIntentId", paymentIntentId,
                                "chargeId", chargeId,
                                "amount", payment.getAmount(),
                                "currency", payment.getCurrency()
                        ),
                        payment.getOrderNumber(),
                        "STRIPE",
                        null
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        order.setOrderStatus(OrderStatus.PAID);
        order.setPaidAt(paidAt);

        return listingOrderRepo.save(order);


    }


    protected void markOrderAsConflictRefundedTx(String sessionId, Long orderId) {
        paymentRepo.findByProviderSessionIdForUpdate(sessionId).ifPresent(payment -> {
            payment.setStatus(PaymentStatus.FAILED);
            paymentRepo.save(payment);
        });

        listingOrderRepo.findByIdForUpdate(orderId).ifPresent(order -> {
            order.setOrderStatus(OrderStatus.CANCELLED);
            listingOrderRepo.save(order);
        });
    }


    private static InventoryItem getInventoryItem(ListingOrderItem item) {
        InventoryItem inventory = item.getInventoryItem();

        // Do not silently overwrite inventory sold to another buyer.
        if (inventory.getStatus() == InventoryStatus.SOLD) {
            throw new IllegalStateException(
                    "Inventory conflict: item " + item.getId()
                            + " is already sold"
            );
        }

        inventory.setStatus(InventoryStatus.SOLD);
        inventory.setReservedUntil(null);
        return inventory;
    }



    @Transactional
    private void finalizePaidCheckoutReconciliation(Session session) {
        try {
            if (!"paid".equals(session.getPaymentStatus())) {
                throw new IllegalStateException(
                        "Cannot finalize unpaid Checkout Session: " + session.getId()
                );
            }

            Map<String, String> metadata = session.getMetadata();
            String orderId = metadata == null ? null : metadata.get("order_id");

            if (orderId == null || orderId.isBlank()) {
                throw new IllegalStateException(
                        "Checkout Session does not contain orderId: " + session.getId()
                );
            }

            Payment payment = paymentRepo
                    .findByProviderSessionIdForUpdate(session.getId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Payment not found for session: " + session.getId()
                    ));

            if (payment.getStatus() == PaymentStatus.PAID) {
                log.info("Payment already finalized for session {}", session.getId());
                return;
            }

            ListingOrder order = listingOrderRepo
                    .findByIdForUpdate(Long.valueOf(orderId))
                    .orElseThrow(() -> new IllegalStateException(
                            "Order not found: " + orderId
                    ));

            if (payment.getListingOrder() == null
                    || !payment.getListingOrder().getId().equals(order.getId())) {
                throw new IllegalStateException(
                        "Stripe session, payment and order do not match"
                );
            }

            // Verify the actual Stripe PaymentIntent before processing.
            String paymentIntentId = session.getPaymentIntent();

            if (paymentIntentId == null || paymentIntentId.isBlank()) {
                throw new IllegalStateException(
                        "Checkout Session has no PaymentIntent: " + session.getId()
                );
            }

            PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);

            if (!"succeeded".equals(intent.getStatus())) {
                throw new IllegalStateException(
                        "PaymentIntent is not successful: " + intent.getStatus()
                );
            }

            // Check whether all inventory items have already been sold.
            List<ListingOrderItem> orderItems =
                    listingOrderItemRepo.findByListingOrderId(order.getId());

            boolean allItemsSold = !orderItems.isEmpty()
                    && orderItems.stream()
                    .allMatch(orderItem ->
                            orderItem.getInventoryItem() != null
                                    && orderItem.getInventoryItem().getStatus()
                                    == InventoryStatus.SOLD
                    );

            if (order.getOrderStatus() == OrderStatus.PROCESSING && allItemsSold) {

                log.warn(
                        "Duplicate payment detected. Refunding Stripe PaymentIntent {} for order {}",
                        paymentIntentId,
                        order.getOrderNumber()
                );

                // Immediately refund the successful Stripe payment.
                RefundCreateParams refundParams = RefundCreateParams.builder()
                        .setPaymentIntent(paymentIntentId)
                        .setReason(RefundCreateParams.Reason.DUPLICATE)
                        .putMetadata("payment_ledger_id", orderId)
                        .putMetadata("checkout_session_id", session.getId())
                        .build();

                RequestOptions requestOptions = RequestOptions.builder()
                        .setIdempotencyKey("duplicate-payment-refund-" + session.getId())
                        .build();

                Refund refund = Refund.create(refundParams, requestOptions);

                log.info(
                        "Stripe refund created. Refund ID: {}, status: {}, order: {}",
                        refund.getId(),
                        refund.getStatus(),
                        order.getOrderNumber()
                );

                // Store the refund state only after Stripe accepts the request.
                payment.setStatus(PaymentStatus.REFUNDED);
                payment.setStripePaymentIntentId(paymentIntentId);
                payment.setStripeChargeId(intent.getLatestCharge());
                payment.setStripeRefundId(refund.getId());
                paymentRepo.save(payment);

                // Cancel the duplicate order.
                order.setOrderStatus(OrderStatus.CANCELLED);
                listingOrderRepo.save(order);

                orderItems.forEach(item -> {
                    item.setOrderItemStatus(OrderItemStatus.CANCELLED);
                    listingOrderItemRepo.save(item);
                });

                log.warn(
                        "Duplicate order {} cancelled and refund {} initiated",
                        order.getOrderNumber(),
                        refund.getId()
                );

                return;
            }

            // Normal successful payment processing.
            Instant paidAt = Instant.now();

            payment.setStatus(PaymentStatus.PAID);
            payment.setPaidAt(paidAt);
            payment.setStripePaymentIntentId(paymentIntentId);
            payment.setStripeChargeId(intent.getLatestCharge());

            order.setOrderStatus(OrderStatus.PAID);
            order.setPaidAt(paidAt);

            for (ListingOrderItem item : orderItems) {
                InventoryItem inventory = item.getInventoryItem();

                if (inventory == null) {
                    throw new IllegalStateException(
                            "Missing inventory item for order item: " + item.getId()
                    );
                }

                inventory.setStatus(InventoryStatus.SOLD);
                inventory.setReservedUntil(null);
                inventory.setReservedBy(null);

                inventoryItemRepo.save(inventory);

                item.setOrderItemStatus(OrderItemStatus.PAID);
                listingOrderItemRepo.save(item);
            }

            paymentRepo.save(payment);

            // These operations must themselves be idempotent.
            serviceChargeService.createCharge(order);
            sellerPayoutService.createPayouts(order);
            sellerProfileService.updateSellerTotalSales(order.getItems());
            shipmentService.createShipment(order.getItems());
            cartService.deleteCartById(order.getBuyer().getId());

            sendNotifications(order);

            log.info(
                    "Payment finalized successfully for order {}",
                    order.getOrderNumber()
            );

        } catch (StripeException e) {
            log.error(
                    "Stripe error while reconciling Checkout Session {}",
                    session.getId(),
                    e
            );

            throw new IllegalStateException(
                    "Stripe payment reconciliation failed",
                    e
            );

        } catch (Exception e) {
            log.error(
                    "Error while reconciling Checkout Session {}",
                    session.getId(),
                    e
            );

            throw new IllegalStateException(
                    "Checkout payment reconciliation failed",
                    e
            );
        }
    }

    @Transactional
    public void handleDelayedPaymentIntentSuccess(Event event) throws StripeException {

        Object stripeObject = event.getDataObjectDeserializer().deserializeUnsafe();

        if (!(stripeObject instanceof PaymentIntent paymentIntent)) {
            log.warn("Unexpected payload in payment_intent.succeeded event.");
            return;
        }

        String paymentIntentId = paymentIntent.getId();

        String purpose = paymentIntent.getMetadata() == null
                ? null
                : paymentIntent.getMetadata().get("payment_purpose");

        if (purpose == null || purpose.isBlank()) {
            throw new IllegalStateException(
                    "Missing payment_purpose for PaymentIntent: " + paymentIntentId
            );
        }

        // The webhook does not necessarily contain an expanded Charge object.
        // Retrieve the Charge ID directly.
        String chargeId = paymentIntent.getLatestCharge();

        if (chargeId == null || chargeId.isBlank()) {
            throw new IllegalStateException(
                    "Charge ID unavailable for successful PaymentIntent: "
                            + paymentIntentId
            );
        }

        switch (purpose) {

            // ============================================================
            // STANDARD ORDER PAYMENT
            // ============================================================

            case "ORDER" -> {

                String transferGroup = paymentIntent.getTransferGroup();

                if (transferGroup == null || transferGroup.isBlank()) {
                    throw new IllegalStateException(
                            "Missing transfer_group for PaymentIntent: "
                                    + paymentIntentId
                    );
                }

                Payment payment = paymentRepo.findByOrderNumber(transferGroup)
                        .orElse(null);

                if (payment == null) {
                    log.warn(
                            "Payment record not found for PaymentIntent: {}",
                            paymentIntentId
                    );
                    return;
                }

                // Prevent duplicate webhook processing.
                if (payment.getStatus() == PaymentStatus.PAID) {
                    return;
                }

                ListingOrder order = payment.getListingOrder();

                if (order == null) {
                    throw new IllegalStateException(
                            "Order not found for PaymentIntent: " + paymentIntentId
                    );
                }

                // --------------------------------------------------------
                // ORDER WAS CANCELLED BEFORE PAYMENT CONFIRMATION
                // --------------------------------------------------------

                if (order.getOrderStatus() == OrderStatus.CANCELLED) {

                    ListingOrder restoredOrder =
                            executeDelayedPaymentSuccessFulfillment(
                                    order.getId(),
                                    chargeId
                            );

                    if (restoredOrder != null) {

                        serviceChargeService.createCharge(restoredOrder);

                        sellerPayoutService.createPayouts(restoredOrder);

                        sellerProfileService.updateSellerTotalSales(
                                restoredOrder.getItems()
                        );

                        shipmentService.createShipment(
                                restoredOrder.getItems()
                        );

                        cartService.deleteCartById(
                                restoredOrder.getBuyer().getId()
                        );

                        sendNotifications(restoredOrder);

                    } else {

                        // Refund late payment when order cannot be restored.
                        RefundCreateParams refundParams =
                                RefundCreateParams.builder()
                                        .setCharge(chargeId)
                                        .setReason(
                                                RefundCreateParams.Reason.DUPLICATE
                                        )
                                        .build();

                        Refund.create(refundParams);

                        executeCheckoutCancellationTx(
                                payment.getProviderSessionId(),
                                order.getId()
                        );
                    }

                    return;
                }

                // --------------------------------------------------------
                // NORMAL ORDER PAYMENT
                // --------------------------------------------------------

                if (order.getOrderStatus() == OrderStatus.PROCESSING) {

                    ListingOrder finalizedOrder =
                            executeFinalizationTx(
                                    payment.getProviderSessionId(),
                                    order.getId(),
                                    paymentIntentId,
                                    chargeId
                            );

                    if (finalizedOrder == null) {
                        return;
                    }

                    serviceChargeService.createCharge(finalizedOrder);

                    sellerPayoutService.createPayouts(finalizedOrder);

                    sellerProfileService.updateSellerTotalSales(
                            finalizedOrder.getItems()
                    );

                    shipmentService.createShipment(
                            finalizedOrder.getItems()
                    );

                    cartService.deleteCartById(
                            finalizedOrder.getBuyer().getId()
                    );

                    sendNotifications(finalizedOrder);
                }
            }

            // ============================================================
            // SELLER RETURN SHIPPING PAYMENT
            // ============================================================

            case "RETURN_SHIPPING" -> {

                String disputeIdValue =
                        paymentIntent.getMetadata().get("dispute_id");

                if (disputeIdValue == null || disputeIdValue.isBlank()) {
                    throw new IllegalStateException(
                            "Missing dispute_id for PaymentIntent: "
                                    + paymentIntentId
                    );
                }

                Long disputeId;

                try {
                    disputeId = Long.valueOf(disputeIdValue);
                } catch (NumberFormatException ex) {
                    throw new IllegalStateException(
                            "Invalid dispute_id for PaymentIntent: "
                                    + paymentIntentId,
                            ex
                    );
                }

                Payment payment =
                        paymentRepo.findByDisputeIdForUpdate(disputeId)
                                .orElseThrow(() ->
                                        new IllegalStateException(
                                                "Return shipping payment not found for dispute: "
                                                        + disputeId
                                        )
                                );

                // Prevent a different PaymentIntent from overwriting
                // an already associated payment.
                if (payment.getStripePaymentIntentId() != null
                        && !payment.getStripePaymentIntentId()
                        .equals(paymentIntentId)) {

                    throw new IllegalStateException(
                            "PaymentIntent mismatch for dispute: " + disputeId
                    );
                }

                OrderDispute orderDispute =
                        orderDisputeRepo.findByIdForUpdate(disputeId)
                                .orElseThrow(() ->
                                        new IllegalStateException(
                                                "Return dispute not found: "
                                                        + disputeId
                                        )
                                );

                // --------------------------------------------------------
                // RECORD SUCCESSFUL PAYMENT
                // --------------------------------------------------------

                if (payment.getStatus() != PaymentStatus.PAID) {

                    payment.setStatus(PaymentStatus.PAID);

                    payment.setStripePaymentIntentId(paymentIntentId);

                    payment.setStripeChargeId(chargeId);

                    sellerPayoutService.updateStatus(orderDispute,AuditSource.API,
                            new AuditActor("SYSTEM", "SYSTEM"));

                    paymentRepo.save(payment);
                }

                // --------------------------------------------------------
                // APPROVE RETURN AFTER SELLER PAYS SHIPPING
                // --------------------------------------------------------

                if (orderDispute.getDisputeStatus()
                        == DisputeStatus.AWAITING_RETURN_PAYMENT) {

                    orderDispute.setDisputeStatus(
                            DisputeStatus.APPROVED
                    );

                    orderDisputeRepo.save(orderDispute);

                    shipmentService.createReturnShipment(orderDispute);
                }
            }

            // ============================================================
            // UNKNOWN PAYMENT PURPOSE
            // ============================================================

            default -> log.warn(
                    "Unknown payment purpose: {} for PaymentIntent: {}",
                    purpose,
                    paymentIntentId
            );
        }
    }


    @Transactional
    protected ListingOrder executeDelayedPaymentSuccessFulfillment(Long orderId, String chargeId) {

        // 1. Lock the order row exclusively to prevent concurrent modification checks
        ListingOrder order = listingOrderRepo.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("Order missing for execution: " + orderId));

        // 2. Fetch the corresponding payment tracking row and lock it
        Payment payment = paymentRepo.findByListingOrderId(orderId).stream()
                .filter(p -> p.getProvider() == PaymentProvider.STRIPE)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Payment tracking record missing for order: " + orderId));

        // Re-lock the payment row explicitly to keep locking sequence uniform
        payment = paymentRepo.findById(payment.getId()).orElse(payment);

        // 3. Double-Sale Prevention Validation Check
        for (ListingOrderItem item : order.getItems()) {
            InventoryItem inventory = item.getInventoryItem();

            // Lock the specific physical stock catalog row to ensure we read absolute fresh state
            InventoryItem lockedInventory = inventoryItemRepo.findByIdForUpdate(inventory.getId())
                    .orElseThrow(() -> new IllegalStateException("Inventory item missing: " + inventory.getId()));

            // CRITICAL CONFLICT: The item reservation expired, and someone else bought it in the meantime!
            if (lockedInventory.getStatus() == InventoryStatus.SOLD) {
                log.warn("Inventory item {} is already SOLD to another buyer. Recovery fulfillment impossible.",
                        lockedInventory.getId());
                return null;
            }
        }

        // PATH 4: Inventory is still safely available! Reverse the cancellation and fulfill the order
        log.info("Inventory is still open. Reversing cancellation state for order #{}", order.getOrderNumber());

        Instant paidAt = Instant.now();

        // Capture actual previous payment status for audit
        PaymentStatus previousPaymentStatus = payment.getStatus();

        // Update core payment parameters
        payment.setStatus(PaymentStatus.PAID);
        payment.setPaidAt(paidAt);
        payment.setStripeChargeId(chargeId);
        paymentRepo.save(payment);

        // Record successful delayed payment fulfillment
        Map<String, Object> auditMetadata = new HashMap<>();
        auditMetadata.put("orderNumber", order.getOrderNumber());
        auditMetadata.put("chargeId", chargeId);
        auditMetadata.put("paymentProvider", payment.getProvider().name());
        auditMetadata.put("amount", payment.getAmount());
        auditMetadata.put("currency", payment.getCurrency());
        auditMetadata.put("fulfillmentType", "DELAYED_PAYMENT_RECOVERY");

        businessAuditService.record(
                new AuditEventCommand(
                        "PAYMENT",
                        payment.getId().toString(),
                        "PAYMENT_COMPLETED",
                        previousPaymentStatus != null ? previousPaymentStatus.name() : null,
                        PaymentStatus.PAID.name(),
                        AuditSource.WEBHOOK,
                        "Delayed Stripe payment completed and order fulfillment recovered",
                        auditMetadata,
                        order.getOrderNumber(),
                        "STRIPE",
                        payment.getProviderSessionId()
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        // Update order header statuses
        order.setOrderStatus(OrderStatus.PAID);
        order.setPaidAt(paidAt);

        // Update stock item tables safely to lock down the items permanently
        for (ListingOrderItem item : order.getItems()) {
            InventoryItem lockedInventory = inventoryItemRepo.findByIdForUpdate(item.getInventoryItem().getId()).get();

            lockedInventory.setStatus(InventoryStatus.SOLD);
            lockedInventory.setReservedBy(null);
            lockedInventory.setReservedUntil(null);
            inventoryItemRepo.save(lockedInventory);

            item.setOrderItemStatus(OrderItemStatus.PAID);
            listingOrderItemRepo.save(item);
        }

        ListingOrder savedOrder = listingOrderRepo.save(order);

        // 5. Execute downstream core internal processes safely inside the transaction scope
        serviceChargeService.createCharge(savedOrder);
        sellerPayoutService.createPayouts(savedOrder);
        sellerProfileService.updateSellerTotalSales(savedOrder.getItems());
        cartService.deleteCartById(savedOrder.getBuyer().getId());

        return savedOrder;
    }





    // REMOVED @Transactional to protect the database connection pool from Stripe API latency drops
    public void handleAsyncPaymentFailed(Event event) throws StripeException {
        String paymentIntentId = null;
        String sessionId = null;
        Map<String, String> metadata = null;
        String purpose = null;
        Object stripeObject = event.getDataObjectDeserializer().deserializeUnsafe();

        // 1. Polymorphic Extraction: Handle either Session or PaymentIntent event payloads
        if (stripeObject instanceof Session eventSession) {
            Session session = Session.retrieve(eventSession.getId());
            sessionId = session.getId();
            paymentIntentId = session.getPaymentIntent();
            metadata = session.getMetadata();
            purpose=eventSession.getMetadata() == null
                    ? null
                    : eventSession.getMetadata().get("payment_purpose");
        } else if (stripeObject instanceof PaymentIntent eventIntent) {
            PaymentIntent intent = PaymentIntent.retrieve(eventIntent.getId());
            paymentIntentId = intent.getId();
            metadata = intent.getMetadata();

            purpose=eventIntent.getMetadata() == null
                    ? null
                    : eventIntent.getMetadata().get("payment_purpose");
        } else {
            throw new IllegalStateException("Unexpected object type inside failure event: " + stripeObject.getClass().getName());
        }

        if (paymentIntentId == null || paymentIntentId.isBlank()) {
            throw new IllegalStateException("Failed event object contains no reference to a PaymentIntent");
        }



        if (purpose == null) {
            throw new IllegalStateException(
                    "Missing payment_purpose metadata for session: "
                            + paymentIntentId
            );
        }

        if(purpose.equals("ORDER")){
            String orderIdStr = metadata != null ? metadata.get("order_id") : null;
            if (orderIdStr == null || orderIdStr.isBlank()) {
                throw new IllegalStateException("Failed event payload metadata does not contain an orderId");
            }
            Long orderId = Long.valueOf(orderIdStr);

            // 2. Retrieve definitive state from Stripe API out-of-transaction bounds
            PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);
            String intentStatus = intent.getStatus();

            // Guard Clause A: If it actually succeeded, run successful finalization paths
            if ("succeeded".equals(intentStatus)) {
                log.warn("Async failure event conflicts with successful status for PaymentIntent {}. Reconciling order {}.", paymentIntentId, orderId);
                if (stripeObject instanceof Session session) {
                    finalizePaidCheckoutSession(session);
                } else {
                    // Reconcile raw PaymentIntent via its ID reference using your existing method
                    handleCheckoutCompleted(event);
                }
                return;
            }

            // Guard Clause B: Do not release inventory while the payment is actively processing
            if ("processing".equals(intentStatus)) {
                log.info("PaymentIntent {} is still processing. Keeping inventory reserved for order {}.", paymentIntentId, orderId);
                return;
            }

            // Guard Clause C: Only proceed with eviction if status confirms definitive failure
            if (!"canceled".equals(intentStatus) && !"requires_payment_method".equals(intentStatus)) {
                log.warn("PaymentIntent {} has an unexpected status: {}. Leaving order {} unchanged.", paymentIntentId, intentStatus, orderId);
                return;
            }

            // 3. Delegate to the isolated transactional method for safe database mutations
            this.executeCheckoutCancellationTx(sessionId, orderId);
        }
        if(purpose.equals("RETURN_SHIPPING")){
            String orderIdStr = metadata != null ? metadata.get("dispute_id") : null;
            if (orderIdStr == null || orderIdStr.isBlank()) {
                throw new IllegalStateException("Failed event payload metadata does not contain an orderId");
            }
            Long orderId = Long.valueOf(orderIdStr);

            // 2. Retrieve definitive state from Stripe API out-of-transaction bounds
            PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);
            String intentStatus = intent.getStatus();

            // Guard Clause A: If it actually succeeded, run successful finalization paths
            if ("succeeded".equals(intentStatus)) {
                log.warn("Async failure event conflicts with successful status for PaymentIntent {}. Reconciling order {}.", paymentIntentId, orderId);
                if (stripeObject instanceof Session session) {
                    handleReturnShippingPayment(session);
                } else {
                    // Reconcile raw PaymentIntent via its ID reference using your existing method
                    handleCheckoutCompleted(event);
                }
                return;
            }

            // Guard Clause B: Do not release inventory while the payment is actively processing
            if ("processing".equals(intentStatus)) {
                log.info("PaymentIntent {} is still processing. Keeping inventory reserved for order {}.", paymentIntentId, orderId);
                return;
            }

            // Guard Clause C: Only proceed with eviction if status confirms definitive failure
            if (!"canceled".equals(intentStatus) && !"requires_payment_method".equals(intentStatus)) {
                log.warn("PaymentIntent {} has an unexpected status: {}. Leaving order {} unchanged.", paymentIntentId, intentStatus, orderId);
                return;
            }
        }

    }



    @Transactional
    protected void executeCheckoutCancellationTx(String sessionId, Long orderId) {
        Payment payment = null;

        // If we have a session ID, look up by session
        if (sessionId != null && !sessionId.isBlank()) {
            payment = paymentRepo.findByProviderSessionIdForUpdate(sessionId).orElse(null);
        }

        // Fallback: If sessionId is null (raw PaymentIntent event), look up by Order ID instead
        if (payment == null) {
            payment = paymentRepo.findByListingOrderId(orderId).stream()
                    .filter(p -> p.getProvider() == PaymentProvider.STRIPE)
                    .findFirst()
                    .orElse(null);

            // Re-lock the found payment row explicitly to guarantee safety if a session lock wasn't grabbed
            if (payment != null) {
                payment = paymentRepo.findById(payment.getId()).orElse(null);
            }
        }

        if (payment != null && payment.getStatus() == PaymentStatus.PAID) {
            log.info("Ignoring failed-payment event for already-paid session/payment ID: {}", payment.getId());
            return;
        }

        ListingOrder order = listingOrderRepo.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));

        // Never overwrite a successful or otherwise terminal order
        if (order.getOrderStatus() == OrderStatus.PAID
                || order.getOrderStatus() == OrderStatus.CANCELLED) {
            return;
        }

        if (payment != null) {
            PaymentStatus previousPaymentStatus = payment.getStatus();

            payment.setStatus(PaymentStatus.CANCELLED);
            paymentRepo.save(payment);

            // Audit payment cancellation
            Map<String, Object> paymentAuditMetadata = new HashMap<>();
            paymentAuditMetadata.put("orderNumber", order.getOrderNumber());
            paymentAuditMetadata.put("sessionId", sessionId);
            paymentAuditMetadata.put("provider", payment.getProvider().toString());

            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            payment.getId().toString(),
                            "PAYMENT_CANCELLED",
                            previousPaymentStatus != null ? previousPaymentStatus.name() : null,
                            PaymentStatus.CANCELLED.name(),
                            AuditSource.WEBHOOK,
                            "Stripe payment cancelled",
                            paymentAuditMetadata,
                            order.getOrderNumber(),
                            "STRIPE",
                            sessionId
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );
        }

        OrderStatus previousOrderStatus = order.getOrderStatus();

        order.setOrderStatus(OrderStatus.CANCELLED);

        for (ListingOrderItem item : order.getItems()) {
            InventoryItem inventory = item.getInventoryItem();

            // Release only inventory that is still currently reserved
            if (inventory.getStatus() == InventoryStatus.RESERVED) {
                inventory.setStatus(InventoryStatus.AVAILABLE);
                inventory.setReservedUntil(null);
                inventory.setReservedBy(null);
                inventoryItemRepo.save(inventory);
            }
        }

        listingOrderRepo.save(order);

        // Audit order cancellation
        Map<String, Object> orderAuditMetadata = new HashMap<>();
        orderAuditMetadata.put("orderNumber", order.getOrderNumber());
        orderAuditMetadata.put("sessionId", sessionId);
        orderAuditMetadata.put("releasedInventoryItems", order.getItems().size());

        businessAuditService.record(
                new AuditEventCommand(
                        "ORDER",
                        order.getId().toString(),
                        "ORDER_CANCELLED",
                        previousOrderStatus != null ? previousOrderStatus.name() : null,
                        OrderStatus.CANCELLED.name(),
                        AuditSource.WEBHOOK,
                        "Order cancelled following unsuccessful Stripe payment",
                        orderAuditMetadata,
                        order.getOrderNumber(),
                        "STRIPE",
                        sessionId
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        log.info(
                "Successfully cancelled unpaid order {} and released reserved inventory inside transaction scope.",
                orderId
        );
    }




    @Transactional
    public void handleCheckoutSessionExpired(Event event) throws StripeException {
        // 1. Deserialize the Checkout Session
        Object data= event.getDataObjectDeserializer().deserializeUnsafe();

        Session session = (Session) data;
        String purpose = session.getMetadata() == null
                ? null
                : session.getMetadata().get("payment_purpose");
        if (purpose == null) {
            throw new IllegalStateException(
                    "Missing payment_purpose metadata for session: "
                            + session.getId()
            );
        }
       if(purpose.equals("ORDER")){
           Map<String, String> metadata = session.getMetadata();
           String orderIdStr = metadata != null ? metadata.get("order_id") : null;

           if (orderIdStr == null || orderIdStr.isBlank()) {
               throw new IllegalStateException("Expired Checkout Session does not contain orderId: " + session.getId());
           }
           Long orderId = Long.valueOf(orderIdStr);

           String paymentIntentId = session.getPaymentIntent();
           if (paymentIntentId != null && !paymentIntentId.isBlank()) {
               PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);

               // Guard A: Succeeded in the final seconds of life -> Finalize rather than evicting
               if ("succeeded".equals(intent.getStatus())) {
                   finalizePaidCheckoutSession(session);
                   return;
               }

               // Guard B: Actively processing asynchronous clearance -> Keep reservation alive
               if ("processing".equals(intent.getStatus())) {
                   log.info("PaymentIntent {} is processing. Keeping order {} reserved.", paymentIntentId, orderId);
                   return;
               }
           }

           // 2. DATABASE WORKFLOW BOUNDARY: Hand execution off to the transaction worker helper
           this.executeSessionExpirationTx(session.getId(), orderId);
       }
       if(purpose.equals("RETURN_SHIPPING")){
          handleReturnShippingCheckoutSessionExpired(session);
       }


    }

    @Transactional

    public void handleReturnShippingCheckoutSessionExpired(Session session) {
        Map<String, String> metadata = session.getMetadata();
        String orderIdStr = metadata != null ? metadata.get("dispute_id") : null;

        if (orderIdStr == null || orderIdStr.isBlank()) {
            throw new IllegalStateException("Expired Checkout Session does not contain disputeId: " + orderIdStr);
        }

        Long orderId = Long.valueOf(orderIdStr);
        Payment payment = paymentRepo.findByProviderSessionId(session.getId()).orElse(null);

        if (payment != null) {
            PaymentStatus previousPaymentStatus = payment.getStatus();

            payment.setStatus(PaymentStatus.CANCELLED);
            paymentRepo.save(payment);

            Map<String, Object> paymentAuditMetadata = new HashMap<>();
            paymentAuditMetadata.put("stripeSessionId", session.getId());
            paymentAuditMetadata.put("disputeId", orderId);
            paymentAuditMetadata.put("orderNumber", payment.getOrderNumber());
            paymentAuditMetadata.put("paymentPurpose", "RETURN_SHIPPING");

            businessAuditService.record(
                    new AuditEventCommand(
                            "PAYMENT",
                            payment.getId().toString(),
                            "PAYMENT_CANCELLED",
                            previousPaymentStatus != null ? previousPaymentStatus.name() : null,
                            PaymentStatus.CANCELLED.name(),
                            AuditSource.WEBHOOK,
                            "Return-shipping payment Checkout Session expired",
                            paymentAuditMetadata,
                            payment.getOrderNumber(),
                            "STRIPE",
                            session.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );
        }

        // update dispute to approved by seller for return
        OrderDispute orderDispute = orderDisputeRepo.findByIdForUpdate(orderId).orElse(null);

        if (orderDispute != null && orderDispute.getDisputeStatus() != DisputeStatus.APPROVED) {
            DisputeStatus previousDisputeStatus = orderDispute.getDisputeStatus();

            orderDispute.setDisputeStatus(DisputeStatus.AWAITING_RETURN_PAYMENT);
            orderDisputeRepo.save(orderDispute);

            Map<String, Object> disputeAuditMetadata = new HashMap<>();
            disputeAuditMetadata.put("stripeSessionId", session.getId());
            disputeAuditMetadata.put("disputeId", orderId);
            disputeAuditMetadata.put("paymentId", payment != null ? payment.getId() : null);

            businessAuditService.record(
                    new AuditEventCommand(
                            "DISPUTE",
                            orderDispute.getId().toString(),
                            "RETURN_PAYMENT_EXPIRED",
                            previousDisputeStatus != null ? previousDisputeStatus.name() : null,
                            DisputeStatus.AWAITING_RETURN_PAYMENT.name(),
                            AuditSource.WEBHOOK,
                            "Return-shipping Checkout Session expired; dispute returned to awaiting payment",
                            disputeAuditMetadata,
                            session.getId(),
                            "STRIPE",
                            session.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );

            // create shipping
            shipmentService.createReturnShipment(orderDispute);
        }
    }


    @Transactional

    protected void executeSessionExpirationTx(String sessionId, Long orderId) {
        // 1. Lock down the targeted payment tracker row first
        Payment payment = paymentRepo.findByProviderSessionIdForUpdate(sessionId).orElse(null);

        if (payment == null) {
            log.info("No associated payment tracking record found for session {}", sessionId);
            return;
        }

        if (payment.getStatus() == PaymentStatus.PAID) {
            log.info("Ignoring expired Checkout Session for already-paid payment: {}", sessionId);
            return;
        }

        // 2. Lock down the parent order row
        ListingOrder order = listingOrderRepo.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));

        // If order has already transitioned into a terminal phase, exit early safely
        if (order.getOrderStatus() == OrderStatus.PAID
                || order.getOrderStatus() == OrderStatus.CANCELLED) {
            return;
        }

        log.info("Stripe Session {} is expired. Evicting and cancelling order #{}", sessionId, orderId);

        // 3. Mark transaction trackers as permanently terminated
        PaymentStatus previousPaymentStatus = payment.getStatus();

        payment.setStatus(PaymentStatus.FAILED);
        paymentRepo.save(payment);

        Map<String, Object> paymentAuditMetadata = new HashMap<>();
        paymentAuditMetadata.put("orderNumber", order.getOrderNumber());
        paymentAuditMetadata.put("sessionId", sessionId);
        paymentAuditMetadata.put("provider", payment.getProvider().toString());

        businessAuditService.record(
                new AuditEventCommand(
                        "PAYMENT",
                        payment.getId().toString(),
                        "PAYMENT_FAILED",
                        previousPaymentStatus != null ? previousPaymentStatus.name() : null,
                        PaymentStatus.FAILED.name(),
                        AuditSource.WEBHOOK,
                        "Stripe Checkout Session expired before payment completion",
                        paymentAuditMetadata,
                        order.getOrderNumber(),
                        "STRIPE",
                        sessionId
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        OrderStatus previousOrderStatus = order.getOrderStatus();
        order.setOrderStatus(OrderStatus.CANCELLED);

        // 4. Securely clear reservations using row locks to eliminate dirty read race-conditions
        for (ListingOrderItem item : order.getItems()) {
            InventoryItem inventory = item.getInventoryItem();

            // Explicitly load and lock each physical item row directly from the database table
            InventoryItem lockedInventory = inventoryItemRepo.findByIdForUpdate(inventory.getId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Inventory item missing from system database catalog: " + inventory.getId()));

            InventoryStatus previousInventoryStatus = lockedInventory.getStatus();

            // Return items back to available shopping circulation pools safely
            if (lockedInventory.getStatus() == InventoryStatus.RESERVED) {
                lockedInventory.setStatus(InventoryStatus.AVAILABLE);
                lockedInventory.setReservedUntil(null); // Wipe reservation timestamps completely
                lockedInventory.setReservedBy(null);
                inventoryItemRepo.save(lockedInventory);
            }

            OrderItemStatus previousItemStatus = item.getOrderItemStatus();

            item.setOrderItemStatus(OrderItemStatus.CANCELLED);
            listingOrderItemRepo.save(item);

            Map<String, Object> itemAuditMetadata = new HashMap<>();
            itemAuditMetadata.put("orderNumber", order.getOrderNumber());
            itemAuditMetadata.put("sessionId", sessionId);
            itemAuditMetadata.put("inventoryItemId", inventory.getId());
            itemAuditMetadata.put("previousInventoryStatus",
                    previousInventoryStatus != null ? previousInventoryStatus.name() : null);
            itemAuditMetadata.put("newInventoryStatus",
                    lockedInventory.getStatus() != null ? lockedInventory.getStatus().name() : null);

            businessAuditService.record(
                    new AuditEventCommand(
                            "ORDER_ITEM",
                            item.getId().toString(),
                            "ORDER_ITEM_CANCELLED",
                            previousItemStatus != null ? previousItemStatus.name() : null,
                            OrderItemStatus.CANCELLED.name(),
                            AuditSource.WEBHOOK,
                            "Order item cancelled following Checkout Session expiration",
                            itemAuditMetadata,
                            order.getOrderNumber(),
                            "STRIPE",
                            sessionId
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );
        }

        listingOrderRepo.save(order);

        Map<String, Object> orderAuditMetadata = new HashMap<>();
        orderAuditMetadata.put("orderNumber", order.getOrderNumber());
        orderAuditMetadata.put("sessionId", sessionId);
        orderAuditMetadata.put("cancelledItemsCount", order.getItems().size());

        businessAuditService.record(
                new AuditEventCommand(
                        "ORDER",
                        order.getId().toString(),
                        "ORDER_CANCELLED",
                        previousOrderStatus != null ? previousOrderStatus.name() : null,
                        OrderStatus.CANCELLED.name(),
                        AuditSource.WEBHOOK,
                        "Order cancelled because its Stripe Checkout Session expired",
                        orderAuditMetadata,
                        order.getOrderNumber(),
                        "STRIPE",
                        sessionId
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        log.info(
                "Expired Checkout Session successfully handled. Returned items for order {} back to store catalog.",
                order.getOrderNumber()
        );
    }



    @Transactional
    public void handleCheckoutSessionExpired(Session session) throws StripeException {

        Map<String, String> metadata = session.getMetadata();
        String orderId = metadata != null ? metadata.get("order_id") : null;

        if (orderId == null || orderId.isBlank()) {
            throw new IllegalStateException(
                    "Expired Checkout Session does not contain orderId: " + session.getId()
            );
        }

        // Lock payment first, using the same lock order as finalization.
        Payment payment = paymentRepo
                .findByProviderSessionIdForUpdate(session.getId())
                .orElse(null);

        if (payment == null) {
            log.info("No associated payment for this session {}", session.getId());
            return;
        }

        if (payment.getStatus() == PaymentStatus.PAID) {
            log.info("Ignoring expired Checkout Session for already-paid payment: {}", session.getId());
            return;
        }

        ListingOrder order = listingOrderRepo
                .findByIdForUpdate(Long.valueOf(orderId))
                .orElseThrow(() -> new IllegalStateException(
                        "Order not found: " + orderId
                ));

        // If the order is already in a terminal state, exit early cleanly
        if (order.getOrderStatus() == OrderStatus.PAID
                || order.getOrderStatus() == OrderStatus.CANCELLED) {
            return;
        }

        // If the PaymentIntent has already succeeded, finalize the order instead of cancelling.
        String paymentIntentId = session.getPaymentIntent();
        if (paymentIntentId != null && !paymentIntentId.isBlank()) {

            // lookup stripe for payment
            PaymentIntent intent = PaymentIntent.retrieve(paymentIntentId);

            if ("succeeded".equals(intent.getStatus())) {
                finalizePaidCheckoutSession(session);
                return;
            }

            if ("processing".equals(intent.getStatus())) {
                log.info("PaymentIntent {} is processing. Keeping order {} reserved.", paymentIntentId, orderId);
                return;
            }
        }

    /* ==========================================================================
       TERMINATE DEAD SESSION RESERVATIONS
       ========================================================================== */
        log.info("Stripe Session {} is expired. Evicting and cancelling order #{}", session.getId(), orderId);

        // 1. Terminate payment row records
        PaymentStatus previousPaymentStatus = payment.getStatus();

        payment.setStatus(PaymentStatus.FAILED); // Marks payment as permanently failed
        paymentRepo.save(payment);

        Map<String, Object> paymentAuditMetadata = new HashMap<>();
        paymentAuditMetadata.put("orderNumber", order.getOrderNumber());
        paymentAuditMetadata.put("stripeSessionId", session.getId());
        paymentAuditMetadata.put("paymentIntentId", paymentIntentId);
        paymentAuditMetadata.put("provider", payment.getProvider().toString());

        businessAuditService.record(
                new AuditEventCommand(
                        "PAYMENT",
                        payment.getId().toString(),
                        "PAYMENT_FAILED",
                        previousPaymentStatus != null ? previousPaymentStatus.name() : null,
                        PaymentStatus.FAILED.name(),
                        AuditSource.WEBHOOK,
                        "Stripe Checkout Session expired before payment completion",
                        paymentAuditMetadata,
                        order.getOrderNumber(),
                        "STRIPE",
                        session.getId()
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        // 2. Terminate the parent listing order row status
        OrderStatus previousOrderStatus = order.getOrderStatus();

        order.setOrderStatus(OrderStatus.CANCELLED); // Switch to CANCELLED instead of PROCESSING

        // 3. Restock single-inventory items back into the catalog safely
        for (ListingOrderItem item : order.getItems()) {
            InventoryItem inventory = item.getInventoryItem();

            InventoryStatus previousInventoryStatus = inventory.getStatus();
            OrderItemStatus previousItemStatus = item.getOrderItemStatus();

            // Return items back to available shopping circulation pools instantly
            inventory.setStatus(InventoryStatus.AVAILABLE);
            inventory.setReservedUntil(null); // Wipe old reservation timestamps completely
            inventory.setReservedBy(null);
            inventoryItemRepo.save(inventory);

            item.setOrderItemStatus(OrderItemStatus.CANCELLED);
            listingOrderItemRepo.save(item);

            Map<String, Object> itemAuditMetadata = new HashMap<>();
            itemAuditMetadata.put("orderNumber", order.getOrderNumber());
            itemAuditMetadata.put("stripeSessionId", session.getId());
            itemAuditMetadata.put("inventoryItemId", inventory.getId());
            itemAuditMetadata.put("previousInventoryStatus",
                    previousInventoryStatus != null ? previousInventoryStatus.name() : null);
            itemAuditMetadata.put("newInventoryStatus", InventoryStatus.AVAILABLE.name());

            businessAuditService.record(
                    new AuditEventCommand(
                            "ORDER_ITEM",
                            item.getId().toString(),
                            "ORDER_ITEM_CANCELLED",
                            previousItemStatus != null ? previousItemStatus.name() : null,
                            OrderItemStatus.CANCELLED.name(),
                            AuditSource.WEBHOOK,
                            "Order item cancelled following Stripe Checkout Session expiration",
                            itemAuditMetadata,
                            order.getOrderNumber(),
                            "STRIPE",
                            session.getId()
                    ),
                    new AuditActor("STRIPE", "PAYMENT_PROVIDER")
            );
        }

        listingOrderRepo.save(order);

        Map<String, Object> orderAuditMetadata = new HashMap<>();
        orderAuditMetadata.put("orderNumber", order.getOrderNumber());
        orderAuditMetadata.put("stripeSessionId", session.getId());
        orderAuditMetadata.put("paymentIntentId", paymentIntentId);
        orderAuditMetadata.put("cancelledItemsCount", order.getItems().size());

        businessAuditService.record(
                new AuditEventCommand(
                        "ORDER",
                        order.getId().toString(),
                        "ORDER_CANCELLED",
                        previousOrderStatus != null ? previousOrderStatus.name() : null,
                        OrderStatus.CANCELLED.name(),
                        AuditSource.WEBHOOK,
                        "Order cancelled because its Stripe Checkout Session expired",
                        orderAuditMetadata,
                        order.getOrderNumber(),
                        "STRIPE",
                        session.getId()
                ),
                new AuditActor("STRIPE", "PAYMENT_PROVIDER")
        );

        log.info("Expired Checkout Session successfully handled. Returned items for order {} back to store catalog.",
                order.getOrderNumber());
    }




    @Scheduled(fixedDelay = 30_000)
    @org.springframework.transaction.annotation.Transactional
    public void reconcilePendingPayments() {

        Instant cutoff = Instant.now().minusSeconds(300);

        List<Payment> pendingPayments =
                paymentRepo.findByStatusAndProviderAndCreatedAtBeforeForUpdate(
                        PaymentStatus.PENDING,
                        PaymentProvider.STRIPE,
                        cutoff
                );

        for (Payment payment : pendingPayments) {
            try {
                reconcilePayment(payment.getId());
            } catch (Exception e) {
                log.error(
                        "Failed to reconcile payment {}. It will be retried.",
                        payment.getId(),
                        e
                );
            }
        }
    }

    @Transactional
    public void reconcilePayment(Long paymentId) {

        Payment payment = paymentRepo.findById(paymentId)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment not found: " + paymentId
                ));

        // Another webhook or worker may already have processed it.
        if (payment.getStatus() != PaymentStatus.PENDING) {
            return;
        }

        String sessionId = payment.getProviderSessionId();


        if (sessionId == null || sessionId.isBlank()) {
            log.warn("Pending payment {} has no Stripe Session ID", paymentId);
            return;
        }

        // Query Stripe outside the database transaction.
        Session session = null;
        try {

            session = Session.retrieve(sessionId);
        } catch (StripeException e) {
            log.error("No session created :{}",e.getMessage());
        }
        if(session==null){
            return;
        }

        String purpose = session.getMetadata() == null
                ? null
                : session.getMetadata().get("payment_purpose");
        if (purpose == null) {
            throw new IllegalStateException(
                    "Missing payment_purpose metadata for session: "
                            + session.getId()
            );
        }

        if(purpose.equals("ORDER")){
            if ("paid".equals(session.getPaymentStatus())) {

                // Use your existing idempotent successful-payment finalizer.
                finalizePaidCheckoutReconciliation(session);


                log.info("Reconciled successful payment {}", paymentId);
                return;
            }

            if ("expired".equals(session.getStatus())) {

                //
                try {
                    handleCheckoutSessionExpired(session);
                } catch (StripeException e) {
                    throw new RuntimeException(e);
                }
                return;
            }
        }
        if(purpose.equals("RETURN_SHIPPING")){
            if ("paid".equals(session.getPaymentStatus())) {

                // Use your existing idempotent successful-payment finalizer.
                try {
                    handleReturnShippingPayment(session);
                } catch (StripeException e) {
                    throw new RuntimeException(e);
                }

                log.info("Reconciled successful payment {}", paymentId);
                return;
            }

            if ("expired".equals(session.getStatus())) {

                //session expired and cancel payment
                handleReturnShippingCheckoutSessionExpired(session);
                return;
            }
        }



        // Open, complete-but-unpaid, or other unresolved states:
        // leave the payment unchanged and reconcile again later.
        log.info(
                "Payment {} remains unresolved: sessionStatus={}, paymentStatus={}",
                paymentId,
                session.getStatus(),
                session.getPaymentStatus()
        );



    }




    public void approvePayout(Long payoutId) {
        SellerPayout payout = sellerPayoutService
                .getSellerPayoutById(payoutId);

        if (payout.getStatus() != PayoutStatus.READY_FOR_REVIEW) {
            throw new IllegalStateException(
                    "Payout is not awaiting review"
            );
        }

        ListingOrderItem item = payout.getListingOrderItem();

        // Both conditions must be satisfied.
        if (item.getOrderItemStatus() != OrderItemStatus.PAID
                || item.getReceiptConfirmationStatus()
                != ReceiptConfirmationStatus.CONFIRMED) {
            throw new IllegalStateException(
                    "Payout not allowed: item must be paid and receipt confirmed"
            );
        }

        // Validate shipment exists and has been delivered.
        SellerShipment shipment = shipmentService.getShipments(item.getId());

        if (shipment == null
                || shipment.getShipmentStatus() != ShipmentStatus.DELIVERED) {
            throw new IllegalStateException(
                    "Payout not allowed: shipment has not been delivered"
            );
        }

        // Validate the seller's connected Stripe account.
        String accountId = item.getSeller().getStripeAccountId();

        if (accountId == null || accountId.isBlank()) {
            throw new IllegalStateException(
                    "Payout not allowed: seller has no Stripe account"
            );
        }

        // Validate the seller's payout amount.
        BigDecimal sellerPrice = item.getSellerPrice();

        if (sellerPrice == null || sellerPrice.signum() <= 0) {
            throw new IllegalStateException(
                    "Payout not allowed: invalid seller amount"
            );
        }

        // Validate that the associated order payment exists and is paid.
        Payment payment = paymentRepo
                .findByListingOrderIdAndStatus(
                        item.getListingOrder().getId(),
                        PaymentStatus.PAID
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Payout not allowed: no successful order payment"
                ));

        if (payment.getStripeChargeId() == null
                || payment.getStripeChargeId().isBlank()) {
            throw new IllegalStateException(
                    "Payout not allowed: Stripe charge is missing"
            );
        }

        payout.setStatus(PayoutStatus.APPROVED);
        sellerPayoutService.save(payout);
    }

}

