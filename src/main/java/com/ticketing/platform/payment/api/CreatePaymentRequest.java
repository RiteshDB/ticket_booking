package com.ticketing.platform.payment.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** The client names only an idempotency key. Amount and currency come from the hold. */
public record CreatePaymentRequest(@NotNull UUID requestId) {}
