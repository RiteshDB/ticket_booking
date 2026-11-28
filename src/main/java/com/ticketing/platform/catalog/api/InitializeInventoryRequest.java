package com.ticketing.platform.catalog.api;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record InitializeInventoryRequest(
        @NotNull @DecimalMin("1") @DecimalMax("10000000") @Digits(integer = 8, fraction = 0)
        BigDecimal standardPriceMinor,
        @NotNull @DecimalMin("1") @DecimalMax("10000000") @Digits(integer = 8, fraction = 0)
        BigDecimal premiumPriceMinor,
        @NotBlank @Pattern(regexp = "INR") String currency
) {}

