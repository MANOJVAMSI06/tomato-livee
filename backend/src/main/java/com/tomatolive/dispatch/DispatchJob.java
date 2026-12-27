package com.tomatolive.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_jobs")
public class DispatchJob {

    public enum Status {
        PENDING, PROCESSING, RETRY, COMPLETED, CANCELLED, EXHAUSTED
    }

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Status status;

    @Column(nullable = false)
    private int attempts = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 12;

    @Column(name = "next_run_at", nullable = false)
    private Instant nextRunAt;

    @Column(name = "locked_at")
    private Instant lockedAt;

    @Column(name = "locked_by", length = 100)
    private String lockedBy;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DispatchJob() {}

    public static DispatchJob create(String orderId, int maxAttempts, Instant nextRunAt) {
        DispatchJob j = new DispatchJob();
        Instant now = Instant.now();
        j.id = UUID.randomUUID().toString();
        j.orderId = orderId;
        j.status = Status.PENDING;
        j.attempts = 0;
        j.maxAttempts = maxAttempts;
        j.nextRunAt = nextRunAt;
        j.createdAt = now;
        j.updatedAt = now;
        return j;
    }

    public void markProcessing(String workerId, Instant now) {
        this.status = Status.PROCESSING;
        this.lockedAt = now;
        this.lockedBy = workerId;
        this.attempts++;
        this.updatedAt = now;
    }

    public void markCompleted(Instant now) {
        this.status = Status.COMPLETED;
        this.lockedAt = null;
        this.lockedBy = null;
        this.updatedAt = now;
    }

    public void markCancelled(Instant now) {
        this.status = Status.CANCELLED;
        this.lockedAt = null;
        this.lockedBy = null;
        this.updatedAt = now;
    }

    public void scheduleRetry(Instant nextRunAt, String error, Instant now) {
        this.lockedAt = null;
        this.lockedBy = null;
        this.lastError = error != null && error.length() > 500 ? error.substring(0, 500) : error;
        this.updatedAt = now;
        if (this.attempts >= this.maxAttempts) {
            this.status = Status.EXHAUSTED;
        } else {
            this.status = Status.RETRY;
            this.nextRunAt = nextRunAt;
        }
    }

    public String getId() { return id; }
    public String getOrderId() { return orderId; }
    public Status getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getNextRunAt() { return nextRunAt; }
    public Instant getLockedAt() { return lockedAt; }
    public String getLockedBy() { return lockedBy; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
