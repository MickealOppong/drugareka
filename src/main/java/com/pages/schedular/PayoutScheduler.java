package com.pages.schedular;

import com.pages.service.PayoutProcessingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PayoutScheduler {

    private final PayoutProcessingService payoutProcessingService;


    /**
     * Process eligible seller payouts.
     * Runs twice a day, at 11 am and 5pm
     */
    @Scheduled(
            cron = "${app.scheduling.payout_cron:0 0 9,17 * * *}",
            zone = "Europe/Warsaw"
    )
    public void executePayout() {
        log.info("Payout scheduler started");

        try {
            payoutProcessingService.confirmReceiptAndReleaseFunds();
            log.info("Payout scheduler finished");
        } catch (Exception e) {
            log.error("Payout scheduler execution failed", e);
        }
    }
}