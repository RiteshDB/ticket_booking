package com.ticketing.platform.payment.service;

import org.springframework.http.HttpStatus;

/** A webhook request that is refused before or instead of changing any payment. */
public class WebhookException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private WebhookException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }

    public static WebhookException notConfigured() {
        return new WebhookException(HttpStatus.SERVICE_UNAVAILABLE, "WEBHOOK_NOT_CONFIGURED", "Webhooks are not enabled.");
    }
    public static WebhookException tooLarge() {
        return new WebhookException(HttpStatus.CONTENT_TOO_LARGE, "WEBHOOK_TOO_LARGE", "The request body is too large.");
    }
    public static WebhookException invalidSignature() {
        // One message for every cause, so a caller learns nothing about which check failed.
        return new WebhookException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", "The signature could not be verified.");
    }
    public static WebhookException invalidEvent() {
        return new WebhookException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_EVENT", "The event is malformed.");
    }
    public static WebhookException eventConflict() {
        return new WebhookException(HttpStatus.CONFLICT, "WEBHOOK_EVENT_CONFLICT",
                "This event id was already received with different content.");
    }
}

