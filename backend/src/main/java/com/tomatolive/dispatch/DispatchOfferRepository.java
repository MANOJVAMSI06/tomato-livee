package com.tomatolive.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DispatchOffer o WHERE o.id = :id")
    Optional<DispatchOffer> findByIdForUpdate(@Param("id") String id);

    List<DispatchOffer> findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(
            String riderId, DispatchOffer.Status status, Instant now);

    @Query("SELECT o.riderId, COUNT(o) FROM DispatchOffer o WHERE o.status = 'PENDING' AND o.expiresAt > :now AND o.riderId IN :riderIds GROUP BY o.riderId")
    List<Object[]> countActivePendingOffersByRider(@Param("riderIds") Collection<String> riderIds, @Param("now") Instant now);

    List<DispatchOffer> findByOrderIdAndStatus(String orderId, DispatchOffer.Status status);

    List<DispatchOffer> findByOrderIdOrderByCreatedAtAsc(String orderId);

    List<DispatchOffer> findByStatusAndExpiresAtLessThanEqual(DispatchOffer.Status status, Instant now);

    Optional<DispatchOffer> findFirstByOrderIdAndStatus(String orderId, DispatchOffer.Status status);

    long countByStatus(DispatchOffer.Status status);

    long countByStatusIn(Collection<DispatchOffer.Status> statuses);
}
