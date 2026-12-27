package com.tomatolive.restaurant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "menu_items")
public class MenuItem {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "restaurant_id", nullable = false, length = 36)
    private String restaurantId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false, length = 100)
    private String category;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "is_veg", nullable = false)
    private boolean veg;

    @Column(name = "is_available", nullable = false)
    private boolean available = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public MenuItem() {}

    public static MenuItem create(String restaurantId, String name, String description, String category,
                                  BigDecimal price, String imageUrl, boolean veg) {
        MenuItem m = new MenuItem();
        m.id = UUID.randomUUID().toString();
        m.restaurantId = restaurantId;
        m.name = name;
        m.description = description;
        m.category = category;
        m.price = price;
        m.imageUrl = imageUrl;
        m.veg = veg;
        m.available = true;
        m.createdAt = Instant.now();
        return m;
    }

    public String getId() { return id; }
    public String getRestaurantId() { return restaurantId; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getCategory() { return category; }
    public BigDecimal getPrice() { return price; }
    public String getImageUrl() { return imageUrl; }
    public boolean isVeg() { return veg; }
    public boolean isAvailable() { return available; }
    public Instant getCreatedAt() { return createdAt; }
}
