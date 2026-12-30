package com.pages.service;

import com.pages.audit.AuditActor;
import com.pages.audit.BusinessAuditService;
import com.pages.dto.AuditEventCommand;
import com.pages.enums.*;
import com.pages.exception.EntityNotFoundException;
import com.pages.model.ListingOrderItem;
import com.pages.model.Payment;
import com.pages.model.PayoutException;
import com.pages.model.SellerPayout;
import com.pages.repository.PaymentRepo;
import com.pages.repository.PayoutExceptionRepo;
import com.pages.repository.SellerPayoutRepo;
import com.stripe.exception.StripeException;
import com.stripe.model.*;
import com.stripe.net.RequestOptions;
import com.stripe.param.ChargeRetrieveParams;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.TransferCreateParams;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class PayoutProcessingService {



    private final SellerPayoutRepo sellerPayoutRepo;
    private final PaymentRepo paymentRepo;
    private final PayoutExceptionRepo payoutExceptionRepo;
    private final EmailNotificationService emailNotificationService;
    private final ServiceChargeService serviceChargeService;
    private final BusinessAuditService businessAuditService;



    private void recordPayoutAudit(
            SellerPayout payout,
            String eventType,
            String previousStatus,
            String newStatus,
            String description,
            Map<String, Object> metadata
    ) {
        AuditEventCommand command = new AuditEventCommand(
                "SELLER_PAYOUT",
                String.valueOf(payout.getId()),
                eventType,
                previousStatus,
                newStatus,
                AuditSource.SCHEDULED_TASK,
                description,
                metadata,
                payout.getListingOrderItem() != null
                        && payout.getListingOrderItem().getListingOrder() != null
                        ? payout.getListingOrderItem().getListingOrder().getOrderNumber()
                        : null,
                null,
                null
        );

        businessAuditService.record(
                command,
                new AuditActor("SYSTEM", "SYSTEM")
        );
    }


    @Transactional
    public void createForReview(
            SellerPayout payout,
            PayoutExceptionReason reason,
            String msg
    ) {
        try {
            PayoutException payoutException = PayoutException.builder()
                    .exceptionReason(reason)
                    .seller(payout.getSeller())
                    .sellerPayout(payout)
                    .stripeMessages(msg)
                    .status(PayoutExceptionStatus.PENDING_REVIEW)
                    .build();

            PayoutException savedException =
                    payoutExceptionRepo.save(payoutException);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("payoutExceptionId", savedException.getId());
            metadata.put("exceptionReason", reason.name());
            metadata.put("exceptionStatus", PayoutExceptionStatus.PENDING_REVIEW.name());
            metadata.put("description", msg);

            if (payout.getSeller() != null) {
                metadata.put("sellerId", payout.getSeller().getId());
            }

            recordPayoutAudit(
                    payout,
                    "PAYOUT_REVIEW_REQUIRED",
                    payout.getStatus() != null ? payout.getStatus().name() : null,
                    payout.getStatus() != null ? payout.getStatus().name() : null,
                    "Payout requires manual review: " + reason.name(),
                    metadata
            );

        } catch (Exception e) {
            log.error(
                    "Failed to create payout exception for payout {}",
                    payout.getId(),
                    e
            );
            throw e;
        }
    }



    /**
     * Calculates the seller's proportional share of the actual Stripe fee.
     *
     * @param stripeFee actual Stripe processing fee
     * @param checkoutTotal total amount charged to the buyer
     * @param sellerItemValue seller's gross payout before Stripe fee deduction
     * @param shippingCost courier charge related to order
     * @return seller's share of the Stripe fee, rounded to two decimal places
     */
    public BigDecimal getSellerStripeFeeShare(
            BigDecimal stripeFee,
            BigDecimal checkoutTotal,
            BigDecimal sellerItemValue,
            BigDecimal shippingCost) {

        if (stripeFee == null || checkoutTotal == null
                || sellerItemValue == null || shippingCost == null) {
            throw new IllegalArgumentException(
                    "Stripe fee, checkout total, item value, and shipping cost are required."
            );
        }

        if (checkoutTotal.signum() <= 0
                || stripeFee.signum() < 0
                || sellerItemValue.signum() < 0
                || shippingCost.signum() < 0) {
            throw new IllegalArgumentException(
                    "Amounts must be non-negative and checkout total must be positive."
            );
        }

        BigDecimal sellerFeeBase = sellerItemValue.add(shippingCost);

        return stripeFee
                .multiply(sellerFeeBase)
                .divide(checkoutTotal, 10, RoundingMode.HALF_UP)
                .setScale(2, RoundingMode.HALF_UP);
    }



    /**
     * Retreive stripe fee for a checkout charge
     * @param stripeChargeId
     * @return
     * @throws StripeException
     */
    public BigDecimal getStripeFee(String stripeChargeId)
            throws StripeException {

        ChargeRetrieveParams params = ChargeRetrieveParams.builder()
                .addExpand("balance_transaction")
                .build();

        Charge charge = Charge.retrieve(
                stripeChargeId,
                params,
                null
        );

        BalanceTransaction balanceTransaction =
                charge.getBalanceTransactionObject();

        if (balanceTransaction == null || balanceTransaction.getFee() == null) {
            throw new IllegalStateException(
                    "Stripe balance transaction or fee is not available yet."
            );
        }

        // Stripe returns the fee in the currency's smallest unit.
        return BigDecimal.valueOf(balanceTransaction.getFee())
                .movePointLeft(2)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Deducts the seller's proportional share of the Stripe processing fee
     * before transferring the payout.
     *
     * @param stripeFee actual Stripe processing fee
     * @param checkoutTotal total amount charged to the buyer
     * @param sellerItemValue seller's gross payout before fee deduction
     * @param shippingCost courier charge related to order
     * @return seller's net payout after their share of the Stripe fee
     */
    private BigDecimal getSellerNetAmountAfterStripeFee(
            BigDecimal stripeFee,
            BigDecimal checkoutTotal,
            BigDecimal sellerItemValue,
            BigDecimal shippingCost) {

        BigDecimal sellerStripeFeeShare = getSellerStripeFeeShare(
                stripeFee,
                checkoutTotal,
                sellerItemValue,
                shippingCost
        );

        return sellerItemValue
                .subtract(sellerStripeFeeShare)
                .setScale(2, RoundingMode.HALF_UP);
    }


    @Transactional
    public void confirmReceiptAndReleaseFunds() {

        List<SellerPayout> approvedPayouts =
                sellerPayoutRepo.findByStatus(PayoutStatus.APPROVED);

        log.info("approved payouts count:{}", approvedPayouts.size());

        if (approvedPayouts.isEmpty()) {
            log.info("Payout engine: no approved payouts to process");
            return;
        }

        for (SellerPayout candidate : approvedPayouts) {

            Long payoutId = candidate.getId();

            try {

                // Claim payout before processing.
                SellerPayout payout = claimApprovedPayout(payoutId);

                if (payout == null) {
                    continue;
                }

                // Check seller eligibility.
                SellerStatus sellerStatus = payout.getSeller().getStatus();

                boolean isNotEligible =
                        sellerStatus == SellerStatus.BLOCKED
                                || sellerStatus == SellerStatus.SUSPENDED
                                || sellerStatus == SellerStatus.PENDING;

                if (isNotEligible) {

                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("payoutId", payoutId);
                    metadata.put("sellerId", payout.getSeller().getId());
                    metadata.put("sellerStatus", sellerStatus.name());

                    recordPayoutAudit(
                            payout,
                            "PAYOUT_PROCESSING_BLOCKED",
                            PayoutStatus.PROCESSING.name(),
                            PayoutStatus.PROCESSING.name(),
                            "Payout processing blocked because the seller is not eligible",
                            metadata
                    );

                    // Leave in PROCESSING until administrative review.
                    continue;
                }

                ListingOrderItem item = payout.getListingOrderItem();

                Payment payment = paymentRepo
                        .findByListingOrderIdAndStatus(
                                item.getListingOrder().getId(),
                                PaymentStatus.PAID
                        )
                        .orElseThrow(() -> new IllegalStateException(
                                "No successful payment for payout " + payoutId
                        ));

                String chargeId = payment.getStripeChargeId();

                if (chargeId == null ) {

                    log.error(
                            "Valid Stripe Charge ID is missing for payout: {}",
                            payoutId
                    );

                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("payoutId", payoutId);
                    metadata.put("reason", "STRIPE_CHARGE_ID_MISSING");

                    recordPayoutAudit(
                            payout,
                            "PAYOUT_PROCESSING_BLOCKED",
                            PayoutStatus.PROCESSING.name(),
                            PayoutStatus.PROCESSING.name(),
                            "Payout cannot proceed because the Stripe charge ID is missing or invalid",
                            metadata
                    );

                    returnToApproved(payoutId);
                    continue;
                }

                String accountId = item.getSeller().getStripeAccountId();

                if (accountId == null || accountId.isBlank()) {

                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("payoutId", payoutId);
                    metadata.put("sellerId", item.getSeller().getId());
                    metadata.put("reason", "SELLER_STRIPE_ACCOUNT_MISSING");

                    recordPayoutAudit(
                            payout,
                            "PAYOUT_REVIEW_REQUIRED",
                            PayoutStatus.PROCESSING.name(),
                            PayoutStatus.PROCESSING.name(),
                            "Payout cannot proceed because the seller has no Stripe Connect account",
                            metadata
                    );

                    returnToApproved(payoutId);
                    continue;
                }

                // Seller receives their full agreed sale amount.
                // No ordinary Stripe processing fee is deducted.
                BigDecimal sellerNetPayout = item.getSellerPrice();

                log.info(
                        "Seller payout before eligible chargeback recovery: {}",
                        sellerNetPayout
                );

                // Recover only eligible order-cancellation chargebacks.
                List<SellerPayout> chargeBackPayouts =
                        sellerPayoutRepo.findAllByStatus(PayoutStatus.CHARGE_BACK);

                BigDecimal outStandingFeeToRecover = chargeBackPayouts.stream()
                        .map(SellerPayout::getAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);

                List<Long> chargeBackIds = chargeBackPayouts.stream()
                        .map(SellerPayout::getId)
                        .toList();

                log.info(
                        "Seller payout: {} outstanding eligible chargeback recovery: {}",
                        sellerNetPayout,
                        outStandingFeeToRecover.negate()
                );

                long amountInGrosz = getAmountInGrosz(
                        sellerNetPayout,
                        outStandingFeeToRecover,
                        payoutId
                );

                log.info(
                        "Final seller payout: {} grosz; eligible chargeback recovery: {}",
                        amountInGrosz,
                        outStandingFeeToRecover.negate()
                );

                long availableBalance = getAvailablePlnBalanceInGrosz();

                if (availableBalance < amountInGrosz) {

                    log.warn(
                            "Insufficient Stripe PLN balance for payout # {}. Available: {} grosz, required: {} grosz",
                            payoutId,
                            availableBalance,
                            amountInGrosz
                    );

                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put("payoutId", payoutId);
                    metadata.put("availableBalanceGrosz", availableBalance);
                    metadata.put("requiredAmountGrosz", amountInGrosz);
                    metadata.put("outstandingChargebackRecovery", outStandingFeeToRecover);
                    metadata.put("chargeBackIds", chargeBackIds);
                    metadata.put("reason", "INSUFFICIENT_STRIPE_BALANCE");

                    recordPayoutAudit(
                            payout,
                            "PAYOUT_REVIEW_REQUIRED",
                            PayoutStatus.PROCESSING.name(),
                            PayoutStatus.PROCESSING.name(),
                            "Payout could not proceed because the available Stripe balance was insufficient",
                            metadata
                    );

                    returnToApproved(payoutId);
                    continue;
                }

                Map<String, String> metaMap = new HashMap<>();
                metaMap.put("seller_payout_id", payoutId.toString());
                metaMap.put("charge-back-ids", chargeBackIds.toString());

                String orderNumber = item.getListingOrder().getOrderNumber();

                TransferCreateParams params = TransferCreateParams.builder()
                        .setAmount(amountInGrosz)
                        .setCurrency("pln")
                        .setDestination(accountId)
                        .setSourceTransaction(chargeId)
                        .setTransferGroup(orderNumber)
                        .putAllMetadata(metaMap)
                        .build();

                RequestOptions options = RequestOptions.builder()
                        .setIdempotencyKey("seller-payout-item-" + payoutId)
                        .build();

                Transfer transfer = Transfer.create(params, options);

                // Persist successful transfer.
                markTransferred(
                        payoutId,
                        transfer.getId()
                );

                String email = item.getSeller().getUser().getUsername();

                try {
                    emailNotificationService.sendTransferNotification(
                            email,
                            item.getSellerPrice(),
                            orderNumber,
                            transfer.getId(),
                            BigDecimal.ZERO
                    );
                } catch (Exception emailError) {

                    log.error(
                            "Payout transferred but notification email failed for payout {}: {}",
                            payoutId,
                            emailError.getMessage()
                    );
                }

                log.info(
                        "Payout engine: payout {} transferred successfully; transferId={}",
                        payoutId,
                        transfer.getId()
                );

            } catch (Exception e) {

                log.error(
                        "Payout engine: failed to process payout {} exception: {}",
                        payoutId,
                        e.getMessage(),
                        e
                );

                try {
                    returnToApproved(payoutId);

                    log.info(
                            "Payout engine: returned payout {} to APPROVED state for retry",
                            payoutId
                    );

                } catch (Exception rollbackError) {

                    log.error(
                            "Payout engine: critical failure attempting to return payout {} to APPROVED state: {}",
                            payoutId,
                            rollbackError.getMessage(),
                            rollbackError
                    );
                }
            }
        }
    }

    public static long getAmountInGrosz(BigDecimal sellerNetPayout, BigDecimal outStandingFeeToRecover, Long payoutId) {
        BigDecimal sellerNetPayoutAfterDeductingStripeFeeOnCancelledOrders = sellerNetPayout.add(outStandingFeeToRecover);

        if (sellerNetPayoutAfterDeductingStripeFeeOnCancelledOrders.signum() <= 0) {
            throw new IllegalStateException(
                    "Invalid payout amount for payout " + payoutId
            );
        }

        return sellerNetPayoutAfterDeductingStripeFeeOnCancelledOrders
                .movePointRight(2)
                .longValueExact();
    }

    private  void createPayoutRefund(ListingOrderItem item){
        SellerPayout payout = SellerPayout.builder()
                .listingOrderItem(item)
                .seller(item.getSeller())
                .amount(item.getSellerPrice().negate())
                .sellerNameSnapshot(item.getSellerNameSnapshot())
                .currency("PLN")
                .status(PayoutStatus.REFUND)
                .build();

         sellerPayoutRepo.save(payout);
    }

    public   void createStripeFeeRefund(ListingOrderItem item,BigDecimal fee){
        SellerPayout payout = SellerPayout.builder()
                .listingOrderItem(item)
                .seller(item.getSeller())
                .amount(fee.negate())
                .sellerNameSnapshot(item.getSellerNameSnapshot())
                .currency("PLN")
                .status(PayoutStatus.CHARGE_BACK)
                .build();

        sellerPayoutRepo.save(payout);
    }

    private  void createStripeFeeRelatedToOrderCancellation(ListingOrderItem item,BigDecimal stripeFee){
        SellerPayout payout = SellerPayout.builder()
                .listingOrderItem(item)
                .seller(item.getSeller())
                .amount(stripeFee.negate())
                .sellerNameSnapshot(item.getSellerNameSnapshot())
                .currency("PLN")
                .status(PayoutStatus.CHARGE_BACK)
                .build();

        sellerPayoutRepo.save(payout);
    }


    @Transactional

    public void createRefundForUnconfirmedOrderItem(
            Payment payment,
            ListingOrderItem item
    ) {

        BigDecimal amountToRefund = item.getSellerPrice()
                .add(item.getShippingCost())
                .add(item.getServiceCharge());

        Payment refund = Payment.builder()
                .listingOrder(item.getListingOrder())
                .status(PaymentStatus.AWAITING_REFUND)
                .amount(amountToRefund.negate())
                .currency("PLN")
                .providerSessionId(payment.getProviderSessionId())
                .stripePaymentIntentId(payment.getStripePaymentIntentId())
                .orderNumber(item.getListingOrder().getOrderNumber())
                .provider(PaymentProvider.STRIPE)
                .build();

        paymentRepo.save(refund);

        businessAuditService.record(
                new AuditEventCommand(
                        "PAYMENT",
                        refund.getId().toString(),
                        "REFUND_REQUESTED",
                        null,
                        PaymentStatus.AWAITING_REFUND.name(),
                        AuditSource.API,
                        "Refund requested because seller did not confirm shipment",
                        Map.of(
                                "orderNumber", item.getListingOrder().getOrderNumber(),
                                "orderItemId", item.getId(),
                                "originalPaymentId", payment.getId(),
                                "refundAmount", amountToRefund,
                                "currency", "PLN",
                                "provider", PaymentProvider.STRIPE.name(),
                                "providerSessionId", payment.getProviderSessionId(),
                                "paymentIntentId", payment.getStripePaymentIntentId(),
                                "reason", "SELLER_SHIPMENT_CONFIRMATION_EXPIRED"
                        ),
                        item.getListingOrder().getOrderNumber(),
                        null,
                        null
                )
        );

        //adjust seller payout for refund
        createPayoutRefund(item);

        serviceChargeService.reverseCharge(item);

        //send email confirmation
        String email = item.getListingOrder().getBuyer().getUsername();
        String name = item.getListingOrder().getBuyer().getFirstName();
        String orderNumber = item.getListingOrder().getOrderNumber();
        String itemName = item.getProductNameSnapshot();

        emailNotificationService.sendOrderCancellationRefundEmailToBuyer(
                email,
                name,
                orderNumber,
                itemName,
                amountToRefund
        );
    }


    @Transactional
    public void createRefundForReturnedOrderItem(
            Payment payment,
            ListingOrderItem item
    ) {

        BigDecimal amountToRefund =
                item.getSellerPrice().add(item.getServiceCharge());

        Payment refund = Payment.builder()
                .listingOrder(item.getListingOrder())
                .status(PaymentStatus.AWAITING_REFUND)
                .amount(amountToRefund.negate())
                .currency("PLN")
                .providerSessionId(payment.getProviderSessionId())
                .stripePaymentIntentId(payment.getStripePaymentIntentId())
                .orderNumber(item.getListingOrder().getOrderNumber())
                .provider(PaymentProvider.STRIPE)
                .build();

        Payment savedRefund = paymentRepo.save(refund);

        // Audit refund request. This is not a completed refund.
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("refundPaymentId", savedRefund.getId());
        metadata.put("originalPaymentId", payment.getId());
        metadata.put("orderItemId", item.getId());
        metadata.put("orderNumber", item.getListingOrder().getOrderNumber());
        metadata.put("buyerId", item.getListingOrder().getBuyer().getId());
        metadata.put("refundAmount", amountToRefund);
        metadata.put("currency", "PLN");
        metadata.put("refundStatus", PaymentStatus.AWAITING_REFUND.name());
        metadata.put("reason", "RETURNED_ORDER_ITEM");

        AuditEventCommand auditCommand = new AuditEventCommand(
                "PAYMENT",
                String.valueOf(savedRefund.getId()),
                "REFUND_REQUESTED",
                null,
                PaymentStatus.AWAITING_REFUND.name(),
                AuditSource.API,
                "Refund requested for returned order item",
                metadata,
                item.getListingOrder().getOrderNumber(),
                "STRIPE",
                null
        );

        businessAuditService.record(auditCommand);

        // Adjust seller payout for refund.
        createPayoutRefund(item);

        // Send email confirmation.
        String email = item.getListingOrder().getBuyer().getUsername();
        String name = item.getListingOrder().getBuyer().getFirstName();
        String orderNumber = item.getListingOrder().getOrderNumber();
        String itemName = item.getProductNameSnapshot();

        emailNotificationService.sendOrderCancellationRefundEmailToBuyer(
                email,
                name,
                orderNumber,
                itemName,
                amountToRefund
        );
    }

    @Transactional
    public void createRefundForRejectedItemExcludingServiceCharge(Payment payment,ListingOrderItem item){


        BigDecimal amountToRefund = item.getSellerPrice().add(item.getShippingCost());

        Payment refund = Payment.builder()
                .listingOrder(item.getListingOrder())
                .status(PaymentStatus.AWAITING_REFUND)
                .amount(amountToRefund.negate())
                .currency("PLN")
                .providerSessionId(payment.getProviderSessionId())
                .stripePaymentIntentId(payment.getStripePaymentIntentId())
                .orderNumber(item.getListingOrder().getOrderNumber())
                .provider(PaymentProvider.STRIPE)
                .build();

        paymentRepo.save(refund);

        //adjust seller payout for refund
        createPayoutRefund(item);

        //serviceChargeService.reverseCharge(item);

        //send email confirmation
        String email = item.getListingOrder().getBuyer().getUsername();
        String name = item.getListingOrder().getBuyer().getFirstName();
        String orderNumber = item.getListingOrder().getOrderNumber();
        String itemName = item.getProductNameSnapshot();

        emailNotificationService.sendOrderCancellationRefundEmailToBuyer(email,name,orderNumber,itemName,amountToRefund);
    }

    public Refund processStripeOrderRefund(Payment refund)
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
                    .setReason(RefundCreateParams.Reason.REQUESTED_BY_CUSTOMER)
                    .setAmount(amountInGrosze)
                    .setMetadata(metadata)
                    .build();

            Refund stripeRefund = Refund.create(refundParams);


            log.info(
                    "Stripe refund created: {} grosze, Payment ID: {}, Stripe Refund ID: {}",
                    amountInGrosze,
                    refund.getId(),
                    stripeRefund.getId()
            );
            return stripeRefund;

        } catch (StripeException e) {
            log.error(
                    "Stripe refund failed for Payment ID: {}",
                    refund.getId(),
                    e
            );

            throw e;
        }
    }

    public Refund processStripeSingleIsolatedRefund(Payment refund,BigDecimal amount)
            throws StripeException {

        try {
            long amountInGrosze =amount
                    .abs()
                    .setScale(2, RoundingMode.HALF_UP)
                    .movePointRight(2)
                    .longValueExact();

            Map<String, String> metadata = new HashMap<>();
            metadata.put("payment_ledger_id", String.valueOf(refund.getId()));

            RefundCreateParams refundParams = RefundCreateParams.builder()
                    .setPaymentIntent(refund.getStripePaymentIntentId())
                    .setReason(RefundCreateParams.Reason.REQUESTED_BY_CUSTOMER)
                    .setAmount(amountInGrosze)
                    .setMetadata(metadata)
                    .build();

            Refund stripeRefund = Refund.create(refundParams);


            log.info(
                    "Stripe refund created: {} grosze, Payment ID: {}, Stripe Refund ID: {}",
                    amountInGrosze,
                    refund.getId(),
                    stripeRefund.getId()
            );
            return stripeRefund;

        } catch (StripeException e) {
            log.error(
                    "Stripe refund failed for Payment ID: {}",
                    refund.getId(),
                    e
            );

            throw e;
        }
    }

    @Transactional
    public void refundForUnconfirmedOrder(Payment payment) {

        Payment refund = Payment.builder()
                .listingOrder(payment.getListingOrder())
                .status(PaymentStatus.AWAITING_REFUND)
                .amount(payment.getAmount().negate())
                .currency("PLN")
                .providerSessionId(payment.getProviderSessionId())
                .stripePaymentIntentId(payment.getStripePaymentIntentId())
                .orderNumber(payment.getOrderNumber())
                .provider(PaymentProvider.STRIPE)
                .build();

        paymentRepo.save(refund);

        for( ListingOrderItem item :payment.getListingOrder().getItems()){

            //refund payout
            String sellerName = item.getSellerNameSnapshot();

            SellerPayout payout = SellerPayout.builder()
                    .listingOrderItem(item)
                    .seller(item.getSeller())
                    .amount((item.getSellerPrice().add(item.getShippingCost())).negate())
                    .sellerNameSnapshot(sellerName)
                    .currency("PLN")
                    .status(PayoutStatus.REFUND)
                    .build();

            sellerPayoutRepo.save(payout);

            //reverse service charge earned
            serviceChargeService.reverseCharge(item);


            //send email confirmation
            String email = item.getListingOrder().getBuyer().getUsername();
            String name = item.getListingOrder().getBuyer().getFirstName();
            String orderNumber = item.getListingOrder().getOrderNumber();
            String itemName = item.getProductNameSnapshot();
            emailNotificationService.sendOrderCancellationRefundEmailToBuyer(email,name,orderNumber,itemName,item.getSellerPrice());

        }

    }
    @Transactional
    public void returnToApproved(Long payoutId) {

        SellerPayout payout = sellerPayoutRepo
                .findByIdForUpdate(payoutId)
                .orElse(null);

        if (payout == null) {
            return;
        }

        // Never reset a completed Stripe transfer.
        if (payout.getStatus() != PayoutStatus.PROCESSING) {
            log.warn(
                    "Payout {} was not returned to APPROVED because its current status is {}",
                    payoutId,
                    payout.getStatus()
            );
            return;
        }

        PayoutStatus previousStatus = payout.getStatus();

        payout.setStatus(PayoutStatus.APPROVED);

        SellerPayout savedPayout = sellerPayoutRepo.save(payout);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("payoutId", payoutId);
        metadata.put("retryEligible", true);

        recordPayoutAudit(
                savedPayout,
                "PAYOUT_RETURNED_TO_APPROVED",
                previousStatus.name(),
                PayoutStatus.APPROVED.name(),
                "Payout processing attempt failed; payout returned for retry",
                metadata
        );
    }

    @Transactional
    public SellerPayout claimApprovedPayout(Long payoutId) {

        SellerPayout payout = sellerPayoutRepo
                .findByIdForUpdate(payoutId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payout not found: " + payoutId
                ));

        if (payout.getStatus() != PayoutStatus.APPROVED) {
            return null;
        }

        PayoutStatus previousStatus = payout.getStatus();

        payout.setStatus(PayoutStatus.PROCESSING);

        SellerPayout savedPayout = sellerPayoutRepo.save(payout);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("payoutId", payoutId);
        metadata.put("sellerId", savedPayout.getSeller().getId());
        metadata.put(
                "orderItemId",
                savedPayout.getListingOrderItem().getId()
        );

        recordPayoutAudit(
                savedPayout,
                "PAYOUT_PROCESSING_STARTED",
                previousStatus.name(),
                PayoutStatus.PROCESSING.name(),
                "Payout claimed by the automated payout engine",
                metadata
        );

        return savedPayout;
    }


    @Transactional
    public void markTransferred(Long payoutId, String transferId) {

        SellerPayout payout = sellerPayoutRepo
                .findByIdForUpdate(payoutId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payout not found: " + payoutId
                ));

        if (payout.getStatus() == PayoutStatus.TRANSFERRED
                && transferId.equals(payout.getTransferId())) {
            return;
        }

        if (payout.getStatus() != PayoutStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Payout is not processing: " + payoutId
            );
        }

        PayoutStatus previousStatus = payout.getStatus();

        payout.setTransferId(transferId);
        payout.setStatus(PayoutStatus.TRANSFERRED);

        SellerPayout savedPayout = sellerPayoutRepo.save(payout);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("payoutId", payoutId);
        metadata.put("stripeTransferId", transferId);
        metadata.put("sellerId", savedPayout.getSeller().getId());
        metadata.put(
                "orderItemId",
                savedPayout.getListingOrderItem().getId()
        );
        metadata.put(
                "orderNumber",
                savedPayout.getListingOrderItem()
                        .getListingOrder()
                        .getOrderNumber()
        );
        metadata.put("transferredAt", java.time.Instant.now().toString());

        recordPayoutAudit(
                savedPayout,
                "PAYOUT_TRANSFERRED",
                previousStatus.name(),
                PayoutStatus.TRANSFERRED.name(),
                "Stripe seller payout transfer successfully recorded",
                metadata
        );
    }
/*
    @Transactional
    public void approvedPayout(ListingOrderItem item) {


        SellerPayout payout = sellerPayoutRepo
                .findByListingOrderItemId(item.getId())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payout not found: " + item.getId()
                ));

        if((item.getOrderItemStatus() !=OrderItemStatus.PAID ||item.getReceiptConfirmationStatus()!= ReceiptConfirmationStatus.CONFIRMED)){
            return;
        }
        if (payout.getStatus() == PayoutStatus.APPROVED
                || payout.getStatus() == PayoutStatus.PROCESSING
                || payout.getStatus() == PayoutStatus.TRANSFERRED) {
            return;
        }

        payout.setStatus(PayoutStatus.APPROVED);

        sellerPayoutRepo.save(payout);

    }

 */


    public void approvedPayout(ListingOrderItem item) {

        SellerPayout payout = sellerPayoutRepo
                .findByListingOrderItemId(item.getId())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payout not found: " + item.getId()
                ));

        if (item.getOrderItemStatus() != OrderItemStatus.PAID
                || item.getReceiptConfirmationStatus() != ReceiptConfirmationStatus.CONFIRMED) {
            return;
        }

        if (payout.getStatus() == PayoutStatus.APPROVED
                || payout.getStatus() == PayoutStatus.PROCESSING
                || payout.getStatus() == PayoutStatus.TRANSFERRED) {
            return;
        }

        PayoutStatus previousStatus = payout.getStatus();

        payout.setStatus(PayoutStatus.APPROVED);

        SellerPayout savedPayout = sellerPayoutRepo.save(payout);

        Map<String, Object> metadata = new HashMap<>();

        metadata.put("payoutId", savedPayout.getId());
        metadata.put("orderItemId", item.getId());
        metadata.put(
                "orderNumber",
                item.getListingOrder().getOrderNumber()
        );
        metadata.put(
                "buyerId",
                item.getListingOrder().getBuyer().getId()
        );

        if (savedPayout.getSeller() != null) {
            metadata.put("sellerId", savedPayout.getSeller().getId());
        }

        metadata.put("orderItemStatus", item.getOrderItemStatus().name());
        metadata.put(
                "receiptConfirmationStatus",
                item.getReceiptConfirmationStatus().name()
        );

        AuditEventCommand auditCommand = new AuditEventCommand(
                "SELLER_PAYOUT",
                String.valueOf(savedPayout.getId()),
                "PAYOUT_APPROVED",
                previousStatus.name(),
                PayoutStatus.APPROVED.name(),
                AuditSource.SYSTEM,
                "Seller payout approved following buyer receipt confirmation",
                metadata,
                null,
                null,
                null
        );

        businessAuditService.record(
                auditCommand,
                new AuditActor("SYSTEM", "SYSTEM")
        );
    }

/*
    @Transactional
    public void markTransferred(Long payoutId, String transferId) {

        SellerPayout payout = sellerPayoutRepo
                .findByIdForUpdate(payoutId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payout not found: " + payoutId
                ));

        if (payout.getStatus() == PayoutStatus.TRANSFERRED
                && transferId.equals(payout.getTransferId())) {
            return;
        }

        if (payout.getStatus() != PayoutStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Payout is not processing: " + payoutId
            );
        }

        payout.setTransferId(transferId);
        payout.setStatus(PayoutStatus.TRANSFERRED);

        sellerPayoutRepo.save(payout);
    }

 */

    @Transactional
    public void markProcessing(Long payoutId, String transferId) {

        SellerPayout payout = sellerPayoutRepo
                .findByIdForUpdate(payoutId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payout not found: " + payoutId
                ));

        if (payout.getStatus() == PayoutStatus.TRANSFERRED
                && transferId.equals(payout.getTransferId())) {
            return;
        }

        if (payout.getStatus() != PayoutStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Payout is not processing: " + payoutId
            );
        }

        payout.setTransferId(transferId);
        payout.setStatus(PayoutStatus.TRANSFERRED);

        sellerPayoutRepo.save(payout);
    }

    private long getAvailablePlnBalanceInGrosz() throws StripeException {
        Balance balance = Balance.retrieve();

        return balance.getAvailable()
                .stream()
                .filter(amount -> "pln".equalsIgnoreCase(amount.getCurrency()))
                .mapToLong(Balance.Available::getAmount)
                .sum();
    }
}
