package com.tomatolive.dispatch;

import com.tomatolive.common.BusinessException;
import com.tomatolive.common.OperationalEvent;
import com.tomatolive.common.OperationalEventRepository;
import com.tomatolive.config.AppProperties;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderStatus;
import com.tomatolive.order.OrderStatusHistory;
import com.tomatolive.order.OrderStatusHistoryRepository;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.LocationStore;
import com.tomatolive.rider.Rider;
import com.tomatolive.rider.RiderRepository;
import com.tomatolive.tracking.TrackingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DispatchEngineService {

    private static final Logger log = LoggerFactory.getLogger(DispatchEngineService.class);
    private static final Set<DispatchJob.Status> ACTIVE_JOB_STATUSES =
            Set.of(DispatchJob.Status.PENDING, DispatchJob.Status.PROCESSING, DispatchJob.Status.RETRY);

    private final DispatchJobRepository jobRepository;
    private final DispatchOfferRepository offerRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final LocationStore locationStore;
    private final SurgeScoringService surgeScoringService;
    private final OperationalEventRepository eventRepository;
    private final TrackingService trackingService;
    private final AppProperties props;
    private final TransactionTemplate txTemplate;

    public DispatchEngineService(DispatchJobRepository jobRepository,
                                 DispatchOfferRepository offerRepository,
                                 OrderRepository orderRepository,
                                 OrderStatusHistoryRepository historyRepository,
                                 RestaurantRepository restaurantRepository,
                                 RiderRepository riderRepository,
                                 LocationStore locationStore,
                                 SurgeScoringService surgeScoringService,
                                 OperationalEventRepository eventRepository,
                                 TrackingService trackingService,
                                 AppProperties props,
                                 PlatformTransactionManager txManager) {
        this.jobRepository = jobRepository;
        this.offerRepository = offerRepository;
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
        this.locationStore = locationStore;
        this.surgeScoringService = surgeScoringService;
        this.eventRepository = eventRepository;
        this.trackingService = trackingService;
        this.props = props;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    /**
     * Called inside the SAME database transaction as setting order.status = READY
     * (transactional outbox pattern). Guarantees no READY order is ever lost.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public DispatchJob enqueueForOrder(String orderId, Instant runAt) {
        var existing = jobRepository.findFirstByOrderIdAndStatusIn(orderId, ACTIVE_JOB_STATUSES);
        if (existing.isPresent()) {
            return existing.get();
        }
        DispatchJob job = DispatchJob.create(orderId, props.dispatch().maxRetries(), runAt);
        return jobRepository.save(job);
    }

    @Transactional
    public void cancelPendingDispatchForOrder(String orderId, Instant now) {
        jobRepository.findFirstByOrderIdAndStatusIn(orderId, ACTIVE_JOB_STATUSES)
                .ifPresent(job -> {
                    job.markCancelled(now);
                    jobRepository.save(job);
                });
        List<DispatchOffer> pendingOffers = offerRepository.findByOrderIdAndStatus(orderId, DispatchOffer.Status.PENDING);
        for (DispatchOffer offer : pendingOffers) {
            offer.cancel(now);
            offerRepository.save(offer);
        }
    }

    /**
     * Claims due jobs atomically using FOR UPDATE SKIP LOCKED and processes each safely.
     */
    @Transactional
    public List<String> claimJobIds(String workerId, int batchSize) {
        Instant now = Instant.now();
        List<DispatchJob> claimed = jobRepository.claimDueJobs(now, batchSize);
        for (DispatchJob job : claimed) {
            job.markProcessing(workerId, now);
            jobRepository.save(job);
        }
        return claimed.stream().map(DispatchJob::getId).toList();
    }

    @Transactional
    public void processJob(String jobId) {
        DispatchJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null) return;

        Instant now = Instant.now();
        // Global Lock Ordering Step 1: lock Order first!
        Order order = orderRepository.findByIdForUpdate(job.getOrderId()).orElse(null);
        if (order == null) {
            job.markCancelled(now);
            jobRepository.save(job);
            return;
        }

        if (order.getStatus() != OrderStatus.READY || order.getRiderId() != null) {
            job.markCompleted(now);
            jobRepository.save(job);
            return;
        }

        // If a non-expired PENDING offer already exists, wait until it expires
        var existingPendingOpt = offerRepository.findFirstByOrderIdAndStatus(order.getId(), DispatchOffer.Status.PENDING);
        if (existingPendingOpt.isPresent()) {
            DispatchOffer existing = existingPendingOpt.get();
            if (!existing.isExpiredAt(now)) {
                job.markCompleted(now);
                jobRepository.save(job);
                return;
            }
            existing.expire(now);
            offerRepository.save(existing);
        }

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        if (restaurant == null) {
            job.markCancelled(now);
            jobRepository.save(job);
            return;
        }

        Instant minLastSeen = now.minusSeconds(props.location().offlineThresholdSeconds());
        List<LocationStore.NearbyRider> nearby = locationStore.findNearestOnline(
                restaurant.getLat(),
                restaurant.getLng(),
                props.dispatch().radiusKm(),
                200,
                minLastSeen
        );

        // Exclude riders who already received an offer for this order (unless all nearby were tried)
        Set<String> alreadyTried = offerRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).stream()
                .filter(o -> o.getStatus() == DispatchOffer.Status.EXPIRED || o.getStatus() == DispatchOffer.Status.REJECTED)
                .map(DispatchOffer::getRiderId)
                .collect(Collectors.toSet());

        if (nearby.isEmpty()) {
            order.setDelayReason("NO_RIDERS_AVAILABLE");
            orderRepository.save(order);
            scheduleRetry(job, now, "No online riders within " + props.dispatch().radiusKm() + " km");
            eventRepository.save(OperationalEvent.create("DISPATCH_NO_RIDER", order.getId(), null, "WARN",
                    "No online riders within radius for READY order."));
            return;
        }

        List<String> nearbyIds = nearby.stream().map(LocationStore.NearbyRider::riderId).toList();
        Map<String, Rider> ridersById = riderRepository.findAvailableByIds(nearbyIds).stream()
                .collect(Collectors.toMap(Rider::getId, Function.identity()));
        Map<String, Long> pendingOfferCounts = loadPendingOfferCounts(nearbyIds, now);

        CandidateMatch chosen = selectBestCandidate(nearby, ridersById, pendingOfferCounts, alreadyTried, order, restaurant);
        if (chosen == null && !alreadyTried.isEmpty()) {
            // Allow retrying previously offered riders if everyone has already cycled once
            chosen = selectBestCandidate(nearby, ridersById, pendingOfferCounts, Set.of(), order, restaurant);
        }

        if (chosen == null) {
            String reason = nearby.stream().anyMatch(r -> !ridersById.containsKey(r.riderId()))
                    ? "RIDERS_AT_CAPACITY" : "NO_RIDERS_AVAILABLE";
            order.setDelayReason(reason);
            orderRepository.save(order);
            scheduleRetry(job, now, "All nearby riders are currently at capacity or ineligible");
            return;
        }

        BigDecimal surge = surgeScoringService.computeSurgeMultiplier(now);
        DispatchOffer offer = DispatchOffer.create(
                order.getId(),
                chosen.rider.getId(),
                chosen.nearby.distanceKm(),
                chosen.score.roundedScore(),
                chosen.score.batched(),
                surge,
                now,
                props.dispatch().offerTimeoutSeconds()
        );
        try {
            offerRepository.saveAndFlush(offer);
            job.markCompleted(now);
            jobRepository.save(job);
            eventRepository.save(OperationalEvent.create("OFFER_CREATED", order.getId(), chosen.rider.getId(), "INFO",
                    String.format("Offered order to rider (%.2f km, batched=%s, surge=%.2fx, expires in %ds).",
                            chosen.nearby.distanceKm(), chosen.score.batched(), surge.doubleValue(),
                            props.dispatch().offerTimeoutSeconds())));
            log.info("Offer {} created for order {} -> rider {} (dist={}km, batched={})",
                    offer.getId(), order.getId(), chosen.rider.getId(), chosen.nearby.distanceKm(), chosen.score.batched());
        } catch (DataIntegrityViolationException ex) {
            // Safety net hit: another worker already inserted a pending offer
            log.info("Duplicate pending offer prevented by DB unique index for order {}", order.getId());
            job.markCompleted(now);
            jobRepository.save(job);
        }
    }

    private Map<String, Long> loadPendingOfferCounts(List<String> riderIds, Instant now) {
        if (riderIds.isEmpty()) return Map.of();
        Map<String, Long> map = new java.util.HashMap<>();
        for (Object[] row : offerRepository.countActivePendingOffersByRider(riderIds, now)) {
            map.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        return map;
    }

    private CandidateMatch selectBestCandidate(List<LocationStore.NearbyRider> nearby,
                                               Map<String, Rider> ridersById,
                                               Map<String, Long> pendingOfferCounts,
                                               Set<String> excludedRiderIds,
                                               Order order,
                                               Restaurant restaurant) {
        return nearby.stream()
                .filter(nr -> !excludedRiderIds.contains(nr.riderId()))
                .filter(nr -> ridersById.containsKey(nr.riderId()))
                .filter(nr -> {
                    Rider rider = ridersById.get(nr.riderId());
                    long pending = pendingOfferCounts.getOrDefault(rider.getId(), 0L);
                    return (rider.getActiveOrders() + pending) < rider.getCapacity();
                })
                .map(nr -> {
                    Rider rider = ridersById.get(nr.riderId());
                    SurgeScoringService.CandidateScore score = surgeScoringService.scoreCandidate(
                            nr.distanceKm(), rider.getId(), rider.getActiveOrders(), rider.getCapacity(), order, restaurant);
                    return score == null ? null : new CandidateMatch(nr, rider, score);
                })
                .filter(m -> m != null)
                .min(Comparator.comparingDouble(m -> m.score.score()))
                .orElse(null);
    }

    private void scheduleRetry(DispatchJob job, Instant now, String reason) {
        long backoffSeconds = Math.min(30L, props.dispatch().retryDelaySeconds() * Math.max(1, Math.min(job.getAttempts(), 4)));
        job.scheduleRetry(now.plusSeconds(backoffSeconds), reason, now);
        jobRepository.save(job);
    }

    /**
     * Public non-transactional wrapper using explicit TransactionTemplate so expired-offer
     * DB writes ALWAYS commit before throwing 409 (and avoids Spring self-invocation pitfalls).
     */
    public AcceptOutcome acceptOffer(String riderId, String offerId, String actorUserId, String actorRole) {
        AcceptResult result = txTemplate.execute(
                status -> acceptOfferTransactional(riderId, offerId, actorUserId, actorRole));
        if (result == null) {
            throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, "ACCEPT_FAILED",
                    "Offer acceptance transaction returned no result.");
        }
        if (result.errorStatus() != null) {
            throw new BusinessException(result.errorStatus(), result.errorCode(), result.errorMessage());
        }
        trackingService.notifyOrderChanged(result.orderId());
        return result.outcome();
    }

    private AcceptResult acceptOfferTransactional(String riderId, String offerId,
                                                  String actorUserId, String actorRole) {
        // Read offer without lock purely to find orderId for consistent lock ordering
        DispatchOffer lookup = offerRepository.findById(offerId).orElse(null);
        if (lookup == null) {
            return AcceptResult.fail(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Dispatch offer not found.");
        }
        if (!lookup.getRiderId().equals(riderId)) {
            return AcceptResult.fail(HttpStatus.FORBIDDEN, "OFFER_NOT_ADDRESSED_TO_RIDER",
                    "This offer is not addressed to rider " + riderId + ".");
        }

        Instant now = Instant.now();

        // STRICT GLOBAL LOCK ORDER: Order -> DispatchOffer -> Rider
        Order order = orderRepository.findByIdForUpdate(lookup.getOrderId()).orElse(null);
        if (order == null) {
            return AcceptResult.fail(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Associated order not found.");
        }
        DispatchOffer offer = offerRepository.findByIdForUpdate(offerId).orElse(null);
        if (offer == null) {
            return AcceptResult.fail(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Dispatch offer not found.");
        }
        Rider rider = riderRepository.findByIdForUpdate(riderId).orElse(null);
        if (rider == null) {
            return AcceptResult.fail(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND", "Rider not found.");
        }

        // Check offer status & server-side expiry clock inside the transaction
        if (offer.getStatus() == DispatchOffer.Status.ACCEPTED) {
            return AcceptResult.fail(HttpStatus.CONFLICT, "OFFER_ALREADY_ACCEPTED",
                    "This offer has already been accepted.");
        }
        if (offer.getStatus() == DispatchOffer.Status.EXPIRED) {
            return AcceptResult.fail(HttpStatus.CONFLICT, "OFFER_EXPIRED",
                    "This offer has expired and can no longer be accepted.");
        }
        if (offer.getStatus() != DispatchOffer.Status.PENDING) {
            return AcceptResult.fail(HttpStatus.CONFLICT, "OFFER_NOT_ACTIVE",
                    "This offer is no longer active (status=" + offer.getStatus() + ").");
        }
        if (offer.isExpiredAt(now)) {
            // Persist expiry AND re-enqueue next rider dispatch job; COMMITS before throwing 409!
            offer.expire(now);
            offerRepository.save(offer);
            if (order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
                order.setDelayReason("OFFER_TIMEOUT");
                orderRepository.save(order);
                enqueueRetryIfAbsent(order.getId(), now);
            }
            eventRepository.save(OperationalEvent.create("OFFER_EXPIRED_ON_ACCEPT", order.getId(), riderId, "WARN",
                    "Rider attempted to accept an expired offer; re-queued for next rider."));
            return AcceptResult.fail(HttpStatus.CONFLICT, "OFFER_EXPIRED",
                    "Offer expired after " + props.dispatch().offerTimeoutSeconds() + " seconds and was re-queued.");
        }

        // Check order eligibility
        if (order.getStatus() == OrderStatus.CANCELLED) {
            offer.cancel(now);
            offerRepository.save(offer);
            return AcceptResult.fail(HttpStatus.CONFLICT, "ORDER_CANCELLED",
                    "Cannot accept offer for a cancelled order.");
        }
        if (order.getRiderId() != null || order.getStatus() != OrderStatus.READY) {
            offer.supersede(now);
            offerRepository.save(offer);
            return AcceptResult.fail(HttpStatus.CONFLICT, "ORDER_ALREADY_ASSIGNED",
                    "This order has already been assigned to another rider.");
        }

        // Atomic capacity verification under Rider row lock
        if (!rider.hasCapacity()) {
            // Immediately release this offer so the order doesn't wait 30s for expiry
            offer.expire(now);
            offerRepository.save(offer);
            if (order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
                enqueueRetryIfAbsent(order.getId(), now);
            }
            return AcceptResult.fail(HttpStatus.CONFLICT, "RIDER_CAPACITY_EXCEEDED",
                    "Rider is already at maximum capacity (" + rider.getCapacity() + ").");
        }

        // Assign atomically!
        rider.incrementActiveOrders();
        riderRepository.save(rider);

        offer.accept(now);
        offerRepository.save(offer);

        order.assignRider(rider.getId(), offer.isBatched(), offer.getSurgeMultiplier(), now);
        order.setDelayReason(null);
        orderRepository.save(order);

        // Supersede any other pending offers (defense in depth)
        for (DispatchOffer other : offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOffer.Status.PENDING)) {
            if (!other.getId().equals(offer.getId())) {
                other.supersede(now);
                offerRepository.save(other);
            }
        }

        // Complete active dispatch job
        jobRepository.findFirstByOrderIdAndStatusIn(order.getId(), ACTIVE_JOB_STATUSES)
                .ifPresent(j -> {
                    j.markCompleted(now);
                    jobRepository.save(j);
                });

        historyRepository.save(OrderStatusHistory.record(
                order.getId(), OrderStatus.READY, OrderStatus.READY,
                actorUserId, actorRole, "Assigned to rider " + rider.getName() + (offer.isBatched() ? " (batched)" : "")));

        eventRepository.save(OperationalEvent.create("OFFER_ACCEPTED", order.getId(), rider.getId(), "INFO",
                String.format("Rider %s accepted order (active=%d/%d, batched=%s).",
                        rider.getName(), rider.getActiveOrders(), rider.getCapacity(), offer.isBatched())));

        log.info("Order {} assigned to rider {} via offer {} (load={}/{})",
                order.getId(), rider.getId(), offer.getId(), rider.getActiveOrders(), rider.getCapacity());

        return AcceptResult.ok(new AcceptOutcome(
                offer.getId(),
                order.getId(),
                rider.getId(),
                order.getStatus().name(),
                rider.getActiveOrders(),
                rider.getCapacity(),
                offer.isBatched(),
                now
        ));
    }

    /**
     * Sweeps expired PENDING offers and re-enqueues dispatch jobs to move orders to the next rider.
     */
    @Transactional
    public int expireOffersAndRequeue() {
        Instant now = Instant.now();
        List<DispatchOffer> expired = offerRepository.findByStatusAndExpiresAtLessThanEqual(DispatchOffer.Status.PENDING, now);
        if (expired.isEmpty()) {
            return 0;
        }
        Set<String> orderIdsToRequeue = new HashSet<>();
        for (DispatchOffer offer : expired) {
            Order order = orderRepository.findByIdForUpdate(offer.getOrderId()).orElse(null);
            DispatchOffer locked = offerRepository.findByIdForUpdate(offer.getId()).orElse(null);
            if (locked == null || locked.getStatus() != DispatchOffer.Status.PENDING) {
                continue;
            }
            locked.expire(now);
            offerRepository.save(locked);
            if (order != null && order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
                order.setDelayReason("OFFER_TIMEOUT");
                orderRepository.save(order);
                orderIdsToRequeue.add(order.getId());
                eventRepository.save(OperationalEvent.create("OFFER_TIMEOUT", order.getId(), locked.getRiderId(), "WARN",
                        "Offer timed out after " + props.dispatch().offerTimeoutSeconds() + "s; searching for next rider."));
            }
        }
        for (String orderId : orderIdsToRequeue) {
            enqueueRetryIfAbsent(orderId, now);
        }
        return expired.size();
    }

    @Transactional
    public int recoverStaleJobs() {
        Instant staleBefore = Instant.now().minusSeconds(30);
        List<DispatchJob> stale = jobRepository.findStaleProcessingJobs(staleBefore);
        Instant now = Instant.now();
        for (DispatchJob job : stale) {
            job.scheduleRetry(now, "Recovered stale PROCESSING job after worker crash/restart", now);
            jobRepository.save(job);
        }
        return stale.size();
    }

    private void enqueueRetryIfAbsent(String orderId, Instant now) {
        if (jobRepository.findFirstByOrderIdAndStatusIn(orderId, ACTIVE_JOB_STATUSES).isEmpty()) {
            jobRepository.save(DispatchJob.create(orderId, props.dispatch().maxRetries(), now));
        }
    }

    private record CandidateMatch(LocationStore.NearbyRider nearby, Rider rider, SurgeScoringService.CandidateScore score) {}

    public record AcceptOutcome(String offerId, String orderId, String riderId, String status,
                                int activeOrders, int capacity, boolean batched, Instant acceptedAt) {}

    private record AcceptResult(AcceptOutcome outcome, String orderId,
                                HttpStatus errorStatus, String errorCode, String errorMessage) {
        static AcceptResult ok(AcceptOutcome o) {
            return new AcceptResult(o, o.orderId(), null, null, null);
        }
        static AcceptResult fail(HttpStatus status, String code, String msg) {
            return new AcceptResult(null, null, status, code, msg);
        }
    }
}
