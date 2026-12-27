package com.tomatolive.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "order_status_history")
public class OrderStatusHistory {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "from_status", length = 32)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 32)
    private String toStatus;

    @Column(name = "actor_user_id", length = 36)
    private String actorUserId;

    @Column(name = "actor_role", length = 32)
    private String actorRole;

    @Column(length = 500)
    private String note;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public OrderStatusHistory() {}

    public static OrderStatusHistory record(String orderId, OrderStatus from, OrderStatus to,
                                            String actorUserId, String actorRole, String note) {
        OrderStatusHistory h = new OrderStatusHistory();
        h.id = UUID.randomUUID().toString();
        h.orderId = orderId;
        h.fromStatus = from != null ? from.name() : null;
        h.toStatus = to.name();
        h.actorUserId = actorUserId;
        h.actorRole = actorRole;
        h.note = note;
        h.createdAt = Instant.now();
        return h;
    }

    public String getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public String getActorUserId() { return actorUserId; }
    public String getActorRole() { return actorRole; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
}
