package com.ticketing.platform.payment.service;

import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.payment.api.WebhookAck;
import com.ticketing.platform.payment.domain.Payment;
import com.ticketing.platform.payment.repository.PaymentRepository;
import com.ticketing.platform.payment.repository.PaymentWebhookEventStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentWebhookService {
    private final PaymentRepository payments;
    private final PaymentSettlementService settlement;
    private final PaymentWebhookEventStore events;
    private final DatabaseTime time;

    public PaymentWebhookService(PaymentRepository payments, PaymentSettlementService settlement,
                                 PaymentWebhookEventStore events, DatabaseTime time) {
        this.payments = payments;
        this.settlement = settlement;
        this.events = events;
        this.time = time;
    }

    /**
     * Applies one verified event. The event row, the payment change, and the recorded outcome
     * commit together, so a crash can never leave an event marked handled while the payment is not.
     */
    @Transactional
    public WebhookAck process(ProviderEvent event, String bodySha256) {
        var stored = events.find(event.eventId());
        if (stored.isPresent()) return duplicate(stored.get(), bodySha256);

        String outcome;
        String reason = null;
        if (!event.isPaymentOutcome()) {
            outcome = "IGNORED";
            reason = "UNSUPPORTED_EVENT_TYPE";
        } else {
            // Not findById: loading the entity before the show lock would leave a stale copy in the
            // session when a concurrent delivery settles the same payment first.
            var terms = payments.findTerms(event.paymentId()).orElse(null);
            if (terms == null) {
                outcome = "REJECTED";
                reason = "PAYMENT_NOT_FOUND";
            } else if (terms.amountMinor() != event.amountMinor()
                    || !terms.currency().equals(event.currency())) {
                outcome = "REJECTED";
                reason = "AMOUNT_MISMATCH";
            } else if (event.type().equals(ProviderEvent.FAILED) && !Payment.isValidFailureCode(event.failureCode())) {
                outcome = "REJECTED";
                reason = "INVALID_FAILURE_CODE";
            } else {
                var attempt = event.type().equals(ProviderEvent.SUCCEEDED)
                        ? settlement.trySucceed(event.paymentId())
                        : settlement.tryFail(event.paymentId(), event.failureCode());
                outcome = attempt.applied() ? "APPLIED" : "REJECTED";
                reason = attempt.applied() ? null : attempt.conflict().getCode();
            }
        }
        var paymentId = event.isPaymentOutcome() && payments.existsById(event.paymentId()) ? event.paymentId() : null;
        boolean inserted = events.insert(event.eventId(), event.type(), paymentId, outcome, reason,
                bodySha256, time.now());
        if (!inserted) return duplicate(events.find(event.eventId()).orElseThrow(), bodySha256);
        return new WebhookAck(outcome, reason, false);
    }

    private static WebhookAck duplicate(PaymentWebhookEventStore.Stored stored, String bodySha256) {
        if (!stored.bodySha256().equals(bodySha256)) throw WebhookException.eventConflict();
        return new WebhookAck(stored.outcome(), stored.reason(), true);
    }
}

