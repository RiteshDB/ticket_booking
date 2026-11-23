package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "venues")
public class Venue extends BaseEntity {
    @Column(nullable = false, length = 150)
    private String name;
    @Column(nullable = false, length = 80)
    private String city;
    @Column(nullable = false, length = 300)
    private String address;
    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;
    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    protected Venue() {}

    public Venue(String name, String city, String address, String timeZone, UUID ownerId) {
        this.name = Objects.requireNonNull(name).trim();
        this.city = Objects.requireNonNull(city).trim();
        this.address = Objects.requireNonNull(address).trim();
        this.timeZone = Objects.requireNonNull(timeZone).trim();
        this.ownerId = Objects.requireNonNull(ownerId);
    }

    public String getName() { return name; }
    public String getCity() { return city; }
    public String getAddress() { return address; }
    public String getTimeZone() { return timeZone; }
    public UUID getOwnerId() { return ownerId; }
}
