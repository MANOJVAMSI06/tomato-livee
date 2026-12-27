package com.tomatolive.order;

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
@Table(name = "orders")
public class Order {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "customer_id", nullable = false, length = 36)
    private String customerId;

    @Column(name = "restaurant_id", nullable = false, length = 36)
    private String restaurantId;

    @Column(name = "rider_id", length = 36)
    private String riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 32)
    private PaymentStatus paymentStatus = PaymentStatus.PENDING;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total;

    @Column(name = "delivery_address", length = 500)
    private String deliveryAddress;

    @Column(name = "delivery_lat", nullable = false)
    private double deliveryLat;

    @Column(name = "delivery_lng", nullable = false)
    private double deliveryLng;

    @Column(name = "surge_multiplier", nullable = false, precision = 4, scale = 2)
    private BigDecimal surgeMultiplier = new BigDecimal("1.00");

    @Column(name = "is_batched", nullable = false)
    private boolean batched = false;

    @Column(name = "delay_reason", length = 64)
    private String delayReason;

    @Column(name = "cancellation_reason", length = 300)
    private String cancellationReason;

    @Column(name = "placed_at", nullable = false)
    private Instant placedAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Order() {}

    public static Order place(String customerId, String restaurantId, BigDecimal total,
                              String deliveryAddress, double deliveryLat, double deliveryLng) {
        Order o = new Order();
        Instant now = Instant.now();
        o.id = UUID.randomUUID().toString();
        o.customerId = customerId;
        o.restaurantId = restaurantId;
        o.status = OrderStatus.PLACED;
        o.paymentStatus = PaymentStatus.PENDING;
        o.total = total.setScale(2, RoundingMode.HALF_UP);
        o.deliveryAddress = deliveryAddress;
        o.deliveryLat = deliveryLat;
        o.deliveryLng = deliveryLng;
        o.surgeMultiplier = new BigDecimal("1.00");
        o.batched = false;
        o.placedAt = now;
        o.updatedAt = now;
        return o;
    }

    public void transitionTo(OrderStatus next, Instant now, String reason) {
        this.status = next;
        this.updatedAt = now;
        switch (next) {
            case ACCEPTED -> this.acceptedAt = now;
            case READY -> this.readyAt = now;
            case PICKED_UP -> this.pickedUpAt = now;
            case DELIVERED -> {
                this.deliveredAt = now;
                this.delayReason = null;
            }
            case CANCELLED -> {
                this.cancelledAt = now;
                this.cancellationReason = reason;
            }
            default -> {}
        }
    }

    public void assignRider(String riderId, boolean batched, BigDecimal surgeMultiplier, Instant now) {
        if (this.riderId != null) {
            throw new IllegalStateException("Order is already assigned to rider " + this.riderId);
        }
        this.riderId = riderId;
        this.batched = batched;
        if (surgeMultiplier != null) {
            this.surgeMultiplier = surgeMultiplier.setScale(2, RoundingMode.HALF_UP);
        }
        this.assignedAt = now;
        this.updatedAt = now;
    }

    public void markPaymentSucceeded(Instant now) {
        this.paymentStatus = PaymentStatus.SUCCEEDED;
        this.updatedAt = now;
    }

    public void setDelayReason(String delayReason) {
        this.delayReason = delayReason;
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public String getCustomerId() { return customerId; }
    public String getRestaurantId() { return restaurantId; }
    public String getRiderId() { return riderId; }
    public OrderStatus getStatus() { return status; }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public BigDecimal getTotal() { return total; }
    public String getDeliveryAddress() { return deliveryAddress; }
    public double getDeliveryLat() { return deliveryLat; }
    public double getDeliveryLng() { return deliveryLng; }
    public BigDecimal getSurgeMultiplier() { return surgeMultiplier; }
    public boolean isBatched() { return batched; }
    public String getDelayReason() { return delayReason; }
    public String getCancellationReason() { return cancellationReason; }
    public Instant getPlacedAt() { return placedAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getReadyAt() { return readyAt; }
    public Instant getAssignedAt() { return assignedAt; }
    public Instant getPickedUpAt() { return pickedUpAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
