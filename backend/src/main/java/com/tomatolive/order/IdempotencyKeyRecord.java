package com.tomatolive.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "idempotency_keys",
        uniqueConstraints = @UniqueConstraint(name = "uq_customer_idempotency_key", columnNames = {"customer_id", "idempotency_key"}))
public class IdempotencyKeyRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "customer_id", nullable = false, length = 36)
    private String customerId;

    @Column(name = "idempotency_key", nullable = false, length = 255)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public IdempotencyKeyRecord() {}

    public static IdempotencyKeyRecord create(String customerId, String idempotencyKey,
                                              String requestFingerprint, String orderId) {
        IdempotencyKeyRecord r = new IdempotencyKeyRecord();
        r.id = UUID.randomUUID().toString();
        r.customerId = customerId;
        r.idempotencyKey = idempotencyKey;
        r.requestFingerprint = requestFingerprint;
        r.orderId = orderId;
        r.createdAt = Instant.now();
        return r;
    }

    public String getId() { return id; }
    public String getCustomerId() { return customerId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestFingerprint() { return requestFingerprint; }
    public String getOrderId() { return orderId; }
    public Instant getCreatedAt() { return createdAt; }
}
