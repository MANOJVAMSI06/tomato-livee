package com.tomatolive.order;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKeyRecord, String> {
    Optional<IdempotencyKeyRecord> findByCustomerIdAndIdempotencyKey(String customerId, String idempotencyKey);
}
