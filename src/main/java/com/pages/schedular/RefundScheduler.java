package com.pages.schedular;

import com.pages.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RefundScheduler {


private final PaymentService paymentService;
    /**
     * Process eligible seller payouts.
     * Runs again 2 minutes after the previous execution finishes.
     */
    @Scheduled(
            cron = "${app.scheduling.refund_cron:0 */30 * * * *}",
            zone = "Europe/Warsaw"
    )
    public void executeRefund() {
        log.info("Refund scheduler started");

        try {
                paymentService.executeStripeRefund();
            log.info("Refund scheduler finished");
        } catch (Exception e) {
            log.error("Refund scheduler execution failed", e);
        }
    }



    /**
     * Process eligible seller payouts.
     * Runs again 2 minutes after the previous execution finishes.
     */
    //@Scheduled(cron = "0 0 9,17 * * *", zone = "Europe/Warsaw")
    @Scheduled(fixedDelay = 120_000)
    public void reconcileRefund() {
        log.info("Reconciling refund to stripe ledger started");

        try {
            paymentService.reconcileRefundToStripeLedge();
            log.info("Reconciling refund to stripe ledger finished");
        } catch (Exception e) {
            log.error("Reconciliation to stripe ledger finished", e);
        }
    }




}
