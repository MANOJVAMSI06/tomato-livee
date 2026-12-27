package com.tomatolive.rider;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "riders")
public class Rider {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, unique = true, length = 36)
    private String userId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "vehicle_type", nullable = false, length = 50)
    private String vehicleType = "BIKE";

    @Column(nullable = false)
    private int capacity = 2;

    @Column(name = "active_orders", nullable = false)
    private int activeOrders = 0;

    @Column(name = "is_online", nullable = false)
    private boolean online = false;

    @Column(name = "last_lat")
    private Double lastLat;

    @Column(name = "last_lng")
    private Double lastLng;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Rider() {}

    public static Rider create(String userId, String name, String vehicleType, int capacity) {
        Rider r = new Rider();
        r.id = UUID.randomUUID().toString();
        r.userId = userId;
        r.name = name;
        r.vehicleType = vehicleType != null ? vehicleType : "BIKE";
        r.capacity = Math.max(1, Math.min(capacity, 10));
        r.activeOrders = 0;
        r.online = false;
        r.createdAt = Instant.now();
        return r;
    }

    public boolean hasCapacity() {
        return activeOrders < capacity;
    }

    public void incrementActiveOrders() {
        if (activeOrders >= capacity) {
            throw new IllegalStateException("Rider capacity exceeded");
        }
        this.activeOrders++;
    }

    public void decrementActiveOrders() {
        if (this.activeOrders > 0) {
            this.activeOrders--;
        }
    }

    public void updateSnapshot(double lat, double lng, boolean online, Instant lastSeenAt) {
        this.lastLat = lat;
        this.lastLng = lng;
        this.online = online;
        this.lastSeenAt = lastSeenAt;
    }

    public void setOnline(boolean online) { this.online = online; }
    public String getId() { return id; }
    public String getUserId() { return userId; }
    public String getName() { return name; }
    public String getVehicleType() { return vehicleType; }
    public int getCapacity() { return capacity; }
    public int getActiveOrders() { return activeOrders; }
    public boolean isOnline() { return online; }
    public Double getLastLat() { return lastLat; }
    public Double getLastLng() { return lastLng; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getCreatedAt() { return createdAt; }
}
