package com.ticketing.platform.catalog.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateVenueRequest(
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Size(max = 80) String city,
        @NotBlank @Size(max = 300) String address,
        @NotBlank @Size(max = 64) String timeZone
) {
    public CreateVenueRequest {
        if (name != null) name = name.trim();
        if (city != null) city = city.trim();
        if (address != null) address = address.trim();
        if (timeZone != null) timeZone = timeZone.trim();
    }
}
