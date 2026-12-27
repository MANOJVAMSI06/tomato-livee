package com.tomatolive.restaurant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "restaurants")
public class Restaurant {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "owner_user_id", nullable = false, unique = true, length = 36)
    private String ownerUserId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 120)
    private String cuisine;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(nullable = false, precision = 3, scale = 2)
    private BigDecimal rating = new BigDecimal("4.50");

    @Column(name = "avg_prep_minutes", nullable = false)
    private int avgPrepMinutes = 18;

    @Column(name = "delivery_fee", nullable = false, precision = 10, scale = 2)
    private BigDecimal deliveryFee = new BigDecimal("29.00");

    @Column(length = 400)
    private String address;

    @Column(nullable = false)
    private double lat;

    @Column(nullable = false)
    private double lng;

    @Column(name = "is_open", nullable = false)
    private boolean open = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Restaurant() {}

    public static Restaurant create(String ownerUserId, String name, String cuisine, String description,
                                    String imageUrl, BigDecimal rating, int avgPrepMinutes,
                                    BigDecimal deliveryFee, String address, double lat, double lng) {
        Restaurant r = new Restaurant();
        r.id = UUID.randomUUID().toString();
        r.ownerUserId = ownerUserId;
        r.name = name;
        r.cuisine = cuisine;
        r.description = description;
        r.imageUrl = imageUrl;
        r.rating = rating != null ? rating : new BigDecimal("4.50");
        r.avgPrepMinutes = avgPrepMinutes;
        r.deliveryFee = deliveryFee != null ? deliveryFee : new BigDecimal("29.00");
        r.address = address;
        r.lat = lat;
        r.lng = lng;
        r.open = true;
        r.createdAt = Instant.now();
        return r;
    }

    public String getId() { return id; }
    public String getOwnerUserId() { return ownerUserId; }
    public String getName() { return name; }
    public String getCuisine() { return cuisine; }
    public String getDescription() { return description; }
    public String getImageUrl() { return imageUrl; }
    public BigDecimal getRating() { return rating; }
    public int getAvgPrepMinutes() { return avgPrepMinutes; }
    public BigDecimal getDeliveryFee() { return deliveryFee; }
    public String getAddress() { return address; }
    public double getLat() { return lat; }
    public double getLng() { return lng; }
    public boolean isOpen() { return open; }
    public Instant getCreatedAt() { return createdAt; }
}
