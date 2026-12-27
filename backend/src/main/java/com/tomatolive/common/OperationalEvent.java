package com.tomatolive.common;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "operational_events")
public class OperationalEvent {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "event_type", nullable = false, length = 80)
    private String eventType;

    @Column(name = "order_id", length = 36)
    private String orderId;

    @Column(name = "rider_id", length = 36)
    private String riderId;

    @Column(nullable = false, length = 20)
    private String severity;

    @Column(nullable = false, length = 600)
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public OperationalEvent() {
    }

    public static OperationalEvent create(String eventType, String orderId, String riderId,
                                          String severity, String message) {
        OperationalEvent e = new OperationalEvent();
        e.id = UUID.randomUUID().toString();
        e.eventType = eventType;
        e.orderId = orderId;
        e.riderId = riderId;
        e.severity = severity;
        e.message = message.length() > 600 ? message.substring(0, 600) : message;
        e.createdAt = Instant.now();
        return e;
    }

    public String getId() { return id; }
    public String getEventType() { return eventType; }
    public String getOrderId() { return orderId; }
    public String getRiderId() { return riderId; }
    public String getSeverity() { return severity; }
    public String getMessage() { return message; }
    public Instant getCreatedAt() { return createdAt; }
}
