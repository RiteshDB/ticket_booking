package com.ticketing.platform.booking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "booking.holds.sweeper-enabled", havingValue = "true", matchIfMissing = true)
public class HoldExpirySweeper {
    private static final Logger log = LoggerFactory.getLogger(HoldExpirySweeper.class);
    private final SeatHoldService holds;

    public HoldExpirySweeper(SeatHoldService holds) { this.holds = holds; }

    @Scheduled(fixedDelayString = "${booking.holds.sweep-delay-ms:5000}")
    public void sweep() {
        for (var showId : holds.dueShowIds()) {
            try {
                holds.expireShow(showId); // Separate proxied transaction for each show.
            } catch (RuntimeException ex) {
                log.error("Hold cleanup failed for show {}", showId, ex);
            }
        }
    }
}
