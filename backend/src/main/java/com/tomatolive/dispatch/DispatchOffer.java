package com.tomatolive.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_offers")
public class DispatchOffer {

    public enum Status {
        PENDING, ACCEPTED, EXPIRED, REJECTED, CANCELLED, SUPERSEDED
    }

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "rider_id", nullable = false, length = 36)
    private String riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Status status;

    @Column(name = "distance_km", nullable = false)
    private double distanceKm;

    @Column(nullable = false)
    private double score;

    @Column(name = "is_batched", nullable = false)
    private boolean batched;

    @Column(name = "surge_multiplier", nullable = false, precision = 4, scale = 2)
    private BigDecimal surgeMultiplier = new BigDecimal("1.00");

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    public DispatchOffer() {}

    public static DispatchOffer create(String orderId, String riderId, double distanceKm, double score,
                                       boolean batched, BigDecimal surgeMultiplier, Instant now, long timeoutSeconds) {
        DispatchOffer o = new DispatchOffer();
        o.id = UUID.randomUUID().toString();
        o.orderId = orderId;
        o.riderId = riderId;
        o.status = Status.PENDING;
        o.distanceKm = Math.round(distanceKm * 1000.0) / 1000.0;
        o.score = Math.round(score * 1000.0) / 1000.0;
        o.batched = batched;
        o.surgeMultiplier = surgeMultiplier != null ? surgeMultiplier.setScale(2, RoundingMode.HALF_UP) : new BigDecimal("1.00");
        o.createdAt = now;
        o.expiresAt = now.plusSeconds(timeoutSeconds);
        return o;
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(this.expiresAt);
    }

    public void accept(Instant now) {
        this.status = Status.ACCEPTED;
        this.respondedAt = now;
    }

    public void expire(Instant now) {
        this.status = Status.EXPIRED;
        this.respondedAt = now;
    }

    public void cancel(Instant now) {
        this.status = Status.CANCELLED;
        this.respondedAt = now;
    }

    public void supersede(Instant now) {
        this.status = Status.SUPERSEDED;
        this.respondedAt = now;
    }

    public void reject(Instant now) {
        this.status = Status.REJECTED;
        this.respondedAt = now;
    }

    public String getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getRiderId() { return riderId; }
    public Status getStatus() { return status; }
    public double getDistanceKm() { return distanceKm; }
    public double getScore() { return score; }
    public boolean isBatched() { return batched; }
    public BigDecimal getSurgeMultiplier() { return surgeMultiplier; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRespondedAt() { return respondedAt; }
}
