package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.AuditEventCommand;
import com.pages.enums.AuditSource;
import com.pages.enums.OrderItemStatus;
import com.pages.enums.PaymentStatus;
import com.pages.exception.EntityNotFoundException;
import com.pages.exception.InvalidOperationException;
import com.pages.model.ListingOrder;
import com.pages.model.ListingOrderItem;
import com.pages.model.Payment;
import com.pages.repository.PaymentRepo;
import com.stripe.exception.StripeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentRefundLedgerService {

    private final PaymentRepo paymentRepo;
    private final SellerPayoutService sellerPayoutService;
    private final PayoutProcessingService payoutProcessingService;
    private final BusinessAuditService businessAuditService;

    /**
     * Records a seller cancellation refund against the parent order
     * and creates the corresponding negative seller-payout entry.
     */
    @Transactional
    public void createRefundFromSellerCancellation(
            ListingOrderItem item,
            AuditActor auditActor
    ) throws StripeException {

        validateOrderItem(item);
        validateAuditActor(auditActor);

        BigDecimal requestedRefund = item.getSellerPrice();

        validateRefundAmount(requestedRefund);

        ListingOrder order = item.getListingOrder();
        Long orderId = order.getId();

        List<ListingOrderItem> orderItems = order.getItems();

        if (orderItems == null || orderItems.isEmpty()) {
            throw new InvalidOperationException(
                    "Cannot refund an order without items."
            );
        }

        Payment originalPayment = findOriginalPayment(orderId);

        boolean isSingleItemOrder = orderItems.size() == 1;

        boolean isLastRemainingItem = orderItems.stream()
                .filter(orderItem ->
                        !Objects.equals(orderItem.getId(), item.getId()))
                .allMatch(orderItem ->
                        orderItem.getOrderItemStatus() == OrderItemStatus.CANCELLED
                );

        BigDecimal shippingCost = BigDecimal.ZERO;
        BigDecimal serviceCharge = BigDecimal.ZERO;
        BigDecimal refundAmount;

        if (isSingleItemOrder) {

            refundAmount = order.getOrderTotal();

            shippingCost = zeroIfNull(item.getShippingCost());
            serviceCharge = zeroIfNull(item.getServiceCharge());

        } else if (isLastRemainingItem) {

            shippingCost = item.getShippingCost();
            serviceCharge = item.getServiceCharge();

            if (shippingCost == null
                    || shippingCost.compareTo(BigDecimal.ZERO) == 0) {

                shippingCost = orderItems.stream()
                        .filter(orderItem ->
                                orderItem.getSeller() != null
                                        && item.getSeller() != null
                                        && Objects.equals(
                                        orderItem.getSeller().getId(),
                                        item.getSeller().getId()
                                ))
                        .map(ListingOrderItem::getShippingCost)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            }

            if (serviceCharge == null
                    || serviceCharge.compareTo(BigDecimal.ZERO) == 0) {

                serviceCharge = orderItems.stream()
                        .filter(orderItem ->
                                orderItem.getSeller() != null
                                        && item.getSeller() != null
                                        && Objects.equals(
                                        orderItem.getSeller().getId(),
                                        item.getSeller().getId()
                                ))
                        .map(ListingOrderItem::getServiceCharge)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            }

            refundAmount = requestedRefund
                    .add(shippingCost)
                    .add(serviceCharge);

        } else {

            refundAmount = requestedRefund;
        }

        validateRefundAmount(refundAmount);

        // Seller bears the allocated Stripe processing fee.
        BigDecimal stripeFee = payoutProcessingService.getStripeFee(
                originalPayment.getStripeChargeId()
        );

        BigDecimal stripeFeeShare;

        if (isSingleItemOrder) {

            stripeFeeShare = stripeFee;

        } else if (isLastRemainingItem) {

            stripeFeeShare = payoutProcessingService.getSellerStripeFeeShare(
                    stripeFee,
                    order.getOrderTotal(),
                    requestedRefund,
                    shippingCost
            );

        } else {

            stripeFeeShare = payoutProcessingService.getSellerStripeFeeShare(
                    stripeFee,
                    order.getOrderTotal(),
                    refundAmount,
                    BigDecimal.ZERO
            );
        }

        payoutProcessingService.createStripeFeeRefund(
                item,
                stripeFeeShare
        );

        log.info(
                "Seller Stripe fee allocation for item {}: {}",
                item.getId(),
                stripeFeeShare
        );

        log.info(
                "Seller cancellation refund calculation: item={}, itemPrice={}, shipping={}, serviceCharge={}, totalRefund={}",
                item.getId(),
                requestedRefund,
                shippingCost,
                serviceCharge,
                refundAmount
        );

        List<Payment> payments = paymentRepo.findByListingOrderId(orderId);

        BigDecimal netPaidBalance = calculateNetPaidBalance(payments);

        validateRemainingRefundBalance(
                refundAmount,
                netPaidBalance,
                item
        );

        Payment refund = buildRefund(
                order,
                originalPayment,
                refundAmount
        );

        Payment savedRefund = paymentRepo.save(refund);

        sellerPayoutService.createRefund(item);

        recordRefundAudit(
                savedRefund,
                originalPayment,
                item,
                "SELLER_CANCELLATION_REFUND_CREATED",
                "Refund ledger entry created following seller cancellation.",
                auditActor
        );

        log.info(
                "Refund ledger entry created for item {}: amount={}",
                item.getId(),
                refundAmount
        );
    }

    /**
     * Refunds item price and service charge following a buyer return.
     */
    @Transactional
    public void createRefundFromReturn(
            ListingOrderItem item,
            AuditActor auditActor
    ) throws StripeException {

        validateOrderItem(item);
        validateAuditActor(auditActor);

        BigDecimal requestedRefund = zeroIfNull(item.getSellerPrice())
                .add(zeroIfNull(item.getServiceCharge()));

        validateRefundAmount(requestedRefund);

        ListingOrder order = item.getListingOrder();
        Long orderId = order.getId();

        Payment originalPayment = findOriginalPayment(orderId);

        log.info(
                "Return refund calculation: item={}, itemPrice={}, serviceCharge={}, shipping={}, totalRefund={}",
                item.getId(),
                item.getSellerPrice(),
                item.getServiceCharge(),
                item.getShippingCost(),
                requestedRefund
        );

        List<Payment> payments = paymentRepo.findByListingOrderId(orderId);

        BigDecimal netPaidBalance = calculateNetPaidBalance(payments);

        validateRemainingRefundBalance(
                requestedRefund,
                netPaidBalance,
                item
        );

        Payment refund = buildRefund(
                order,
                originalPayment,
                requestedRefund
        );

        Payment savedRefund = paymentRepo.save(refund);

        sellerPayoutService.createRefund(item);

        recordRefundAudit(
                savedRefund,
                originalPayment,
                item,
                "BUYER_RETURN_REFUND_CREATED",
                "Refund ledger entry created following buyer return approval.",
                auditActor
        );

        log.info(
                "Return refund ledger entry created for item {}: amount={}",
                item.getId(),
                requestedRefund
        );
    }

    /**
     * Refunds item price only, excluding service charge.
     */
    @Transactional
    public void createRefundFromReturnExcludingServiceCharge(
            ListingOrderItem item,
            AuditActor auditActor
    ) throws StripeException {

        validateOrderItem(item);
        validateAuditActor(auditActor);

        BigDecimal requestedRefund = item.getSellerPrice();

        validateRefundAmount(requestedRefund);

        ListingOrder order = item.getListingOrder();
        Long orderId = order.getId();

        Payment originalPayment = findOriginalPayment(orderId);

        log.info(
                "Return refund excluding service charge: item={}, itemPrice={}, serviceCharge={}, shipping={}, totalRefund={}",
                item.getId(),
                requestedRefund,
                item.getServiceCharge(),
                item.getShippingCost(),
                requestedRefund
        );

        List<Payment> payments = paymentRepo.findByListingOrderId(orderId);

        BigDecimal netPaidBalance = calculateNetPaidBalance(payments);

        validateRemainingRefundBalance(
                requestedRefund,
                netPaidBalance,
                item
        );

        Payment refund = buildRefund(
                order,
                originalPayment,
                requestedRefund
        );

        Payment savedRefund = paymentRepo.save(refund);

        sellerPayoutService.createRefund(item);

        recordRefundAudit(
                savedRefund,
                originalPayment,
                item,
                "BUYER_RETURN_REFUND_CREATED",
                "Buyer return refund recorded excluding the service charge.",
                auditActor
        );

        log.info(
                "Return refund excluding service charge created for item {}: amount={}",
                item.getId(),
                requestedRefund
        );
    }



    /**
     * Records the seller service-charge adjustment for a buyer return.
     */
    @Transactional
    public void debitServiceChargeToSellerForBuyerRefund(
            ListingOrderItem orderItem,
            AuditActor auditActor
    ) {

        if (orderItem == null) {
            throw new InvalidOperationException(
                    "Cannot process a service-charge adjustment without an order item."
            );
        }

        validateAuditActor(auditActor);

        sellerPayoutService.createServiceChargeDueToBuyerReturn(
                orderItem
        );
    }

    /**
     * Creates a buyer refund ledger entry.
     */
    @Transactional
    public void createBuyerRefund(
            ListingOrderItem item,
            AuditActor auditActor
    ) throws StripeException {

        validateOrderItem(item);
        validateAuditActor(auditActor);

        BigDecimal requestedRefund = item.getSellerPrice();

        validateRefundAmount(requestedRefund);

        ListingOrder order = item.getListingOrder();
        Long orderId = order.getId();

        List<ListingOrderItem> orderItems = order.getItems();

        if (orderItems == null || orderItems.isEmpty()) {
            throw new InvalidOperationException(
                    "Cannot refund an order without items."
            );
        }

        Payment originalPayment = findOriginalPayment(orderId);

        int itemCount = orderItems.size();

        boolean isAllCancelled = orderItems.stream()
                .allMatch(orderItem ->
                        orderItem.getOrderItemStatus() == OrderItemStatus.CANCELLED
                );

        BigDecimal refundAmount;

        if (itemCount == 1) {

            refundAmount = order.getOrderTotal();

        } else if (isAllCancelled) {

            BigDecimal shippingCost = zeroIfNull(item.getShippingCost());

            refundAmount = requestedRefund.add(shippingCost);

        } else {

            refundAmount = requestedRefund;
        }

        validateRefundAmount(refundAmount);

        List<Payment> payments = paymentRepo.findByListingOrderId(orderId);

        BigDecimal netPaidBalance = calculateNetPaidBalance(payments);

        validateRemainingRefundBalance(
                refundAmount,
                netPaidBalance,
                item
        );

        Payment refund = buildRefund(
                order,
                originalPayment,
                refundAmount
        );

        Payment savedRefund = paymentRepo.save(refund);

        recordRefundAudit(
                savedRefund,
                originalPayment,
                item,
                "BUYER_REFUND_LEDGER_CREATED",
                "Buyer refund recorded in the internal payment ledger.",
                auditActor
        );

        log.info(
                "Buyer refund ledger entry created for item {}: amount={}",
                item.getId(),
                refundAmount
        );
    }

    // =========================================================
    // SHARED VALIDATION AND REFUND HELPERS
    // =========================================================

    private void validateOrderItem(ListingOrderItem item) {

        if (item == null || item.getListingOrder() == null) {
            throw new InvalidOperationException(
                    "Cannot refund an item without an associated order."
            );
        }
    }

    private void validateAuditActor(AuditActor auditActor) {

        if (auditActor == null) {
            throw new InvalidOperationException(
                    "Audit actor is required for refund operations."
            );
        }
    }

    private Payment findOriginalPayment(Long orderId) {

        return paymentRepo.findByListingOrderIdAndStatus(
                orderId,
                PaymentStatus.PAID
        ).orElseThrow(() -> new EntityNotFoundException(
                "No successful payment exists for order " + orderId
        ));
    }

    private void validateRefundAmount(BigDecimal amount) {

        if (amount == null || amount.signum() <= 0) {
            throw new InvalidOperationException(
                    "Refund amount must be positive."
            );
        }
    }

    private BigDecimal zeroIfNull(BigDecimal amount) {
        return amount != null ? amount : BigDecimal.ZERO;
    }

    private BigDecimal calculateNetPaidBalance(List<Payment> payments) {

        return payments.stream()
                .filter(payment ->
                        payment.getStatus() == PaymentStatus.PAID
                                || payment.getStatus() == PaymentStatus.AWAITING_REFUND
                                || payment.getStatus() == PaymentStatus.REFUNDED
                )
                .map(Payment::getAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void validateRemainingRefundBalance(
            BigDecimal refundAmount,
            BigDecimal netPaidBalance,
            ListingOrderItem item
    ) {

        if (netPaidBalance.signum() <= 0
                || refundAmount.compareTo(netPaidBalance) > 0) {

            log.warn(
                    "Refund rejected for item {}: requested={}, remaining={}",
                    item.getId(),
                    refundAmount,
                    netPaidBalance
            );

            throw new InvalidOperationException(
                    "Refund exceeds the remaining refundable balance."
            );
        }
    }

    private Payment buildRefund(
            ListingOrder order,
            Payment originalPayment,
            BigDecimal refundAmount
    ) {

        return Payment.builder()
                .listingOrder(order)
                .status(PaymentStatus.AWAITING_REFUND)
                .amount(refundAmount.negate())
                .provider(originalPayment.getProvider())
                .currency(originalPayment.getCurrency())
                .providerSessionId(originalPayment.getProviderSessionId())
                .stripePaymentIntentId(
                        originalPayment.getStripePaymentIntentId()
                )
                .orderNumber(originalPayment.getOrderNumber())
                .build();
    }

    // =========================================================
    // BUSINESS AUDIT
    // =========================================================

    private void recordRefundAudit(
            Payment refund,
            Payment originalPayment,
            ListingOrderItem item,
            String eventType,
            String description,
            AuditActor auditActor
    ) {

        validateAuditActor(auditActor);

        Map<String, Object> metadata = new HashMap<>();

        metadata.put("refundPaymentId", refund.getId());
        metadata.put("originalPaymentId", originalPayment.getId());
        metadata.put("orderId", item.getListingOrder().getId());
        metadata.put("orderNumber", item.getListingOrder().getOrderNumber());
        metadata.put("orderItemId", item.getId());
        metadata.put("refundAmount", refund.getAmount().abs());
        metadata.put("ledgerAmount", refund.getAmount());
        metadata.put("currency", refund.getCurrency());
        metadata.put("refundStatus", refund.getStatus().name());

        AuditEventCommand command = new AuditEventCommand(
                "PAYMENT",
                refund.getId().toString(),
                eventType,
                null,
                refund.getAmount().toPlainString(),
                AuditSource.API,
                description,
                metadata,
                item.getListingOrder().getOrderNumber(),
                null,
                null
        );

        businessAuditService.record(command, auditActor);

        log.info(
                "Business audit recorded. Event: {}, refund ID: {}, actor: {}",
                eventType,
                refund.getId(),
                auditActor
        );
    }
}