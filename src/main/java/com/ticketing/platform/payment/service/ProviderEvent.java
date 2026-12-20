package com.ticketing.platform.payment.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The parts of a provider message this application understands. Parsing is done by hand on a
 * tree so a wrong type is a clear 400 instead of a silent coercion.
 */
public record ProviderEvent(String eventId, String type, UUID paymentId, long amountMinor,
                            String currency, String failureCode) {
    public static final String SUCCEEDED = "payment.succeeded";
    public static final String FAILED = "payment.failed";
    private static final Pattern EVENT_ID = Pattern.compile("[A-Za-z0-9_.-]{8,100}");
    private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9_.]{2,59}");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    public boolean isPaymentOutcome() { return type.equals(SUCCEEDED) || type.equals(FAILED); }

    public static ProviderEvent parse(JsonMapper mapper, byte[] body) {
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (JacksonException e) {
            throw WebhookException.invalidEvent();
        }
        if (root == null || !root.isObject()) throw WebhookException.invalidEvent();
        String eventId = text(root, "eventId");
        String type = text(root, "type");
        if (eventId == null || !EVENT_ID.matcher(eventId).matches()
                || type == null || !TYPE.matcher(type).matches()) {
            throw WebhookException.invalidEvent();
        }
        if (!type.equals(SUCCEEDED) && !type.equals(FAILED)) {
            return new ProviderEvent(eventId, type, null, 0, null, null); // Unknown types are acknowledged and ignored.
        }
        UUID paymentId;
        try {
            String raw = text(root, "paymentId");
            if (raw == null) throw WebhookException.invalidEvent();
            paymentId = UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw WebhookException.invalidEvent();
        }
        JsonNode amount = root.get("amountMinor");
        if (amount == null || !amount.isIntegralNumber() || !amount.canConvertToLong() || amount.asLong() < 1) {
            throw WebhookException.invalidEvent();
        }
        String currency = text(root, "currency");
        if (currency == null || !CURRENCY.matcher(currency).matches()) throw WebhookException.invalidEvent();
        JsonNode code = root.get("failureCode");
        String failureCode = code != null && code.isString() ? code.asString() : null;
        return new ProviderEvent(eventId, type, paymentId, amount.asLong(), currency, failureCode);
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node != null && node.isString() ? node.asString() : null;
    }
}

