
package com.pages.service;

import com.pages.enums.OrderItemStatus;
import com.pages.model.ListingOrder;
import com.pages.model.ListingOrderItem;
import com.pages.model.ServiceCharge;
import com.pages.repository.ServiceChargeRepo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Slf4j
@Service
public class ServiceChargeService {

    @Value("${service.charge.vat-rate}")
    private BigDecimal vatRate;

    private final ServiceChargeRepo serviceChargeRepo;
    private final ServiceChargeWriter serviceChargeWriter;
    private final InvoiceService invoiceService;

    public ServiceChargeService(
            ServiceChargeRepo serviceChargeRepo,
            ServiceChargeWriter serviceChargeWriter,
            InvoiceService invoiceService
    ) {
        this.serviceChargeRepo = serviceChargeRepo;
        this.serviceChargeWriter = serviceChargeWriter;
        this.invoiceService = invoiceService;
    }

    /**
     * Creates a positive service charge for each eligible paid order item.
     * Invoice creation is independent of service charge persistence.
     */
    @Transactional
    public void createCharge(ListingOrder listingOrder) {

        if (listingOrder == null
                || listingOrder.getItems() == null
                || listingOrder.getItems().isEmpty()) {
            return;
        }

        List<ListingOrderItem> itemList = listingOrder.getItems();

        for (ListingOrderItem item : itemList) {

            if (item == null
                    || item.getOrderItemStatus() != OrderItemStatus.PAID) {
                continue;
            }

            boolean chargeExists =
                    serviceChargeRepo
                            .existsByListingOrderItemAndGrossAmountGreaterThan(
                                    item, BigDecimal.ZERO
                            );

            if (chargeExists) {
                log.info(
                        "Service charge already exists for order item ID: {}",
                        item.getId()
                );
                continue;
            }

            BigDecimal grossAmount = item.getServiceCharge();

            if (grossAmount == null
                    || grossAmount.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }

            BigDecimal vatAmount = calculateVat(grossAmount);
            BigDecimal netAmount = grossAmount.subtract(vatAmount);

            ServiceCharge charge = ServiceCharge.builder()
                    .listingOrderItem(item)
                    .buyer(listingOrder.getBuyer())
                    .currency(listingOrder.getCurrency())
                    .description("Service charge earned")
                    .orderNumber(listingOrder.getOrderNumber())
                    .netAmount(netAmount)
                    .vatRate(vatRate)
                    .vatAmount(vatAmount)
                    .grossAmount(grossAmount)
                    .build();

            ServiceCharge savedCharge =
                    serviceChargeWriter.save(charge);

            createInvoiceAfterCommit(savedCharge);

            log.info(
                    "Service charge saved for order item ID: {}",
                    item.getId()
            );
        }
    }

    /**
     * Retained for compatibility with existing code.
     * Not part of the active refund workflow.
     */
    @Transactional
    public void chargeRefundToSellerAccount(ListingOrderItem orderItem) {

        if (orderItem == null
                || orderItem.getOrderItemStatus() != OrderItemStatus.PAID) {
            return;
        }

        BigDecimal grossAmount = orderItem.getServiceCharge();

        if (grossAmount == null
                || grossAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        BigDecimal vatAmount = calculateVat(grossAmount);
        BigDecimal netAmount = grossAmount.subtract(vatAmount);

        ServiceCharge charge = ServiceCharge.builder()
                .listingOrderItem(orderItem)
                .buyer(orderItem.getListingOrder().getBuyer())
                .currency(orderItem.getListingOrder().getCurrency())
                .description("Service charge chargeback for seller cancellation")
                .orderNumber(orderItem.getListingOrder().getOrderNumber())
                .netAmount(netAmount)
                .vatRate(vatRate)
                .vatAmount(vatAmount)
                .grossAmount(grossAmount)
                .build();

        ServiceCharge savedCharge =
                serviceChargeWriter.save(charge);

        log.info(
                "Service charge chargeback saved for order item ID: {}",
                orderItem.getId()
        );
    }

    /**
     * Creates a negative service charge to reverse the original charge.
     */
    @Transactional
    public void reverseCharge(ListingOrderItem item) {

        if (item == null) {
            return;
        }

        boolean reversalExists =
                serviceChargeRepo
                        .existsByListingOrderItemAndGrossAmountLessThan(
                                item, BigDecimal.ZERO
                        );

        if (reversalExists) {
            log.info(
                    "Service charge reversal already exists for order item ID: {}",
                    item.getId()
            );
            return;
        }

        ServiceCharge originalCharge =
                serviceChargeRepo
                        .findFirstByListingOrderItemAndGrossAmountGreaterThanOrderByIdAsc(
                                item, BigDecimal.ZERO
                        )
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "Original service charge not found for order item ID: "
                                                + item.getId()
                                )
                        );

        ServiceCharge reversal = ServiceCharge.builder()
                .listingOrderItem(item)
                .buyer(originalCharge.getBuyer())
                .currency(originalCharge.getCurrency())
                .description("Service charge reversal for unfulfilled order")
                .orderNumber(originalCharge.getOrderNumber())
                .netAmount(originalCharge.getNetAmount().negate())
                .vatRate(originalCharge.getVatRate())
                .vatAmount(originalCharge.getVatAmount().negate())
                .grossAmount(originalCharge.getGrossAmount().negate())
                .build();

        ServiceCharge savedReversal =
                serviceChargeWriter.save(reversal);

        createInvoiceAfterCommit(savedReversal);

        log.info(
                "Negative service charge saved for order item ID: {}",
                item.getId()
        );
    }

    /**
     * Invoice creation must never undo a successfully saved service charge.
     */
    private void createInvoiceAfterCommit(ServiceCharge charge) {

        Long serviceChargeId = charge.getId();

        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            createInvoiceSafely(serviceChargeId);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {

                    @Override
                    public void afterCommit() {
                        createInvoiceSafely(serviceChargeId);
                    }
                }
        );
    }

    private void createInvoiceSafely(Long serviceChargeId) {

        try {
            invoiceService.createInvoice(serviceChargeId);

            log.info(
                    "Invoice created for service charge ID: {}",
                    serviceChargeId
            );

        } catch (Exception ex) {
            log.error(
                    "Service charge {} was saved, but invoice creation failed.",
                    serviceChargeId,
                    ex
            );
        }
    }

    /**
     * Extracts VAT from a gross amount.
     */
    private BigDecimal calculateVat(BigDecimal grossAmount) {

        BigDecimal rateMultiplier = vatRate.divide(
                BigDecimal.valueOf(100).add(vatRate),
                10,
                RoundingMode.HALF_UP
        );

        return grossAmount.multiply(rateMultiplier)
                .setScale(2, RoundingMode.HALF_UP);
    }
}
