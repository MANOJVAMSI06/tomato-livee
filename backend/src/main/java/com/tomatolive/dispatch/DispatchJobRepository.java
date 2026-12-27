package com.tomatolive.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DispatchJobRepository extends JpaRepository<DispatchJob, String> {

    Optional<DispatchJob> findFirstByOrderIdAndStatusIn(String orderId, Collection<DispatchJob.Status> statuses);

    List<DispatchJob> findByOrderIdOrderByCreatedAtDesc(String orderId);

    @Query(value = """
            SELECT * FROM dispatch_jobs
            WHERE status IN ('PENDING', 'RETRY')
              AND next_run_at <= :now
            ORDER BY next_run_at ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<DispatchJob> claimDueJobs(@Param("now") Instant now, @Param("limit") int limit);

    @Query("SELECT j FROM DispatchJob j WHERE j.status = 'PROCESSING' AND j.lockedAt < :staleBefore")
    List<DispatchJob> findStaleProcessingJobs(@Param("staleBefore") Instant staleBefore);

    long countByStatusIn(Collection<DispatchJob.Status> statuses);
}
