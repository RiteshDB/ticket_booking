package com.ticketing.platform.payment.api;

/** Acknowledgement returned to the provider. A 2xx tells it to stop retrying this event. */
public record WebhookAck(String outcome, String reason, boolean duplicate) {
}

