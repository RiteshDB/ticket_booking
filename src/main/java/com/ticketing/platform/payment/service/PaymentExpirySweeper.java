package com.ticketing.platform.payment.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "booking.holds.sweeper-enabled", havingValue = "true", matchIfMissing = true)
public class PaymentExpirySweeper {
    private static final Logger log = LoggerFactory.getLogger(PaymentExpirySweeper.class);
    private final PaymentSettlementService settlement;

    public PaymentExpirySweeper(PaymentSettlementService settlement) { this.settlement = settlement; }

    @Scheduled(fixedDelayString = "${booking.payments.sweep-delay-ms:5000}")
    public void sweep() {
        try {
            int expired = settlement.expireOverdue();
            if (expired > 0) log.info("Expired {} overdue pending payments", expired);
        } catch (RuntimeException ex) {
            log.error("Payment expiry cleanup failed", ex);
        }
    }
}

