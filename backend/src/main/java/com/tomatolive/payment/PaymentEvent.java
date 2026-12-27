package com.tomatolive.payment;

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
@Table(name = "payment_events")
public class PaymentEvent {

    public enum Status {
        PROCESSED, REJECTED, IGNORED
    }

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "event_id", nullable = false, unique = true, length = 255)
    private String eventId;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Status status;

    @Column(name = "signature_header", length = 500)
    private String signatureHeader;

    @Column(name = "raw_payload", nullable = false, columnDefinition = "TEXT")
    private String rawPayload;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    public PaymentEvent() {}

    public static PaymentEvent create(String eventId, String orderId, String eventType,
                                      BigDecimal amount, Status status, String signatureHeader,
                                      String rawPayload) {
        PaymentEvent e = new PaymentEvent();
        e.id = UUID.randomUUID().toString();
        e.eventId = eventId;
        e.orderId = orderId;
        e.eventType = eventType;
        e.amount = amount.setScale(2, RoundingMode.HALF_UP);
        e.status = status;
        e.signatureHeader = signatureHeader;
        e.rawPayload = rawPayload;
        e.receivedAt = Instant.now();
        return e;
    }

    public String getId() { return id; }
    public String getEventId() { return eventId; }
    public String getOrderId() { return orderId; }
    public String getEventType() { return eventType; }
    public BigDecimal getAmount() { return amount; }
    public Status getStatus() { return status; }
    public Instant getReceivedAt() { return receivedAt; }
}
