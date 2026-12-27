package com.tomatolive.admin;

import com.tomatolive.common.OperationalEvent;
import com.tomatolive.common.OperationalEventRepository;
import com.tomatolive.config.AppProperties;
import com.tomatolive.dispatch.DispatchJob;
import com.tomatolive.dispatch.DispatchJobRepository;
import com.tomatolive.dispatch.DispatchOffer;
import com.tomatolive.dispatch.DispatchOfferRepository;
import com.tomatolive.dispatch.SurgeScoringService;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderStatus;
import com.tomatolive.payment.PaymentEventRepository;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.LocationStore;
import com.tomatolive.rider.Rider;
import com.tomatolive.rider.RiderRepository;
import com.tomatolive.support.DelayClassifierService;
import com.tomatolive.tracking.TrackingService;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final DispatchJobRepository jobRepository;
    private final DispatchOfferRepository offerRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final OperationalEventRepository eventRepository;
    private final LocationStore locationStore;
    private final SurgeScoringService surgeScoringService;
    private final DelayClassifierService delayClassifier;
    private final TrackingService trackingService;
    private final AppProperties props;

    public AdminController(OrderRepository orderRepository,
                           RiderRepository riderRepository,
                           RestaurantRepository restaurantRepository,
                           DispatchJobRepository jobRepository,
                           DispatchOfferRepository offerRepository,
                           PaymentEventRepository paymentEventRepository,
                           OperationalEventRepository eventRepository,
                           LocationStore locationStore,
                           SurgeScoringService surgeScoringService,
                           DelayClassifierService delayClassifier,
                           TrackingService trackingService,
                           AppProperties props) {
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.restaurantRepository = restaurantRepository;
        this.jobRepository = jobRepository;
        this.offerRepository = offerRepository;
        this.paymentEventRepository = paymentEventRepository;
        this.eventRepository = eventRepository;
        this.locationStore = locationStore;
        this.surgeScoringService = surgeScoringService;
        this.delayClassifier = delayClassifier;
        this.trackingService = trackingService;
        this.props = props;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        Instant now = Instant.now();
        Instant minSeen = now.minusSeconds(props.location().offlineThresholdSeconds());

        List<Rider> allRiders = riderRepository.findAll();
        List<LocationStore.RiderLocationPoint> onlinePoints = locationStore.getAllOnline(minSeen);
        Set<String> onlineIds = onlinePoints.stream().map(LocationStore.RiderLocationPoint::riderId).collect(Collectors.toSet());

        int totalCapacity = allRiders.stream().filter(r -> onlineIds.contains(r.getId())).mapToInt(Rider::getCapacity).sum();
        int usedCapacity = allRiders.stream().filter(r -> onlineIds.contains(r.getId())).mapToInt(Rider::getActiveOrders).sum();
        double capacityUtilizationPct = totalCapacity == 0 ? 0.0 : Math.round((usedCapacity * 1000.0) / totalCapacity) / 10.0;

        long activeOrders = orderRepository.countByStatusIn(
                Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY, OrderStatus.PICKED_UP));
        long unassignedReady = orderRepository.countByStatusAndRiderIdIsNull(OrderStatus.READY);
        long deliveredOrders = orderRepository.countByStatus(OrderStatus.DELIVERED);
        long cancelledOrders = orderRepository.countByStatus(OrderStatus.CANCELLED);
        long pendingJobs = jobRepository.countByStatusIn(
                Set.of(DispatchJob.Status.PENDING, DispatchJob.Status.PROCESSING, DispatchJob.Status.RETRY));

        long acceptedOffers = offerRepository.countByStatus(DispatchOffer.Status.ACCEPTED);
        long expiredOffers = offerRepository.countByStatus(DispatchOffer.Status.EXPIRED);
        long pendingOffers = offerRepository.countByStatus(DispatchOffer.Status.PENDING);
        long resolvedOffers = acceptedOffers + expiredOffers;
        double acceptRate = resolvedOffers == 0 ? 0.0 : Math.round((acceptedOffers * 1000.0) / resolvedOffers) / 10.0;
        double timeoutRate = resolvedOffers == 0 ? 0.0 : Math.round((expiredOffers * 1000.0) / resolvedOffers) / 10.0;

        // Average dispatch latency (READY -> ASSIGNED) on real assigned orders
        List<Order> assignedOrders = orderRepository.findByStatusIn(
                Set.of(OrderStatus.READY, OrderStatus.PICKED_UP, OrderStatus.DELIVERED)).stream()
                .filter(o -> o.getReadyAt() != null && o.getAssignedAt() != null)
                .toList();
        double avgDispatchLatencySec = assignedOrders.isEmpty() ? 0.0
                : Math.round(assignedOrders.stream()
                        .mapToDouble(o -> Math.max(0.0, Duration.between(o.getReadyAt(), o.getAssignedAt()).toMillis() / 1000.0))
                        .average().orElse(0.0) * 10.0) / 10.0;

        // Real delay breakdown across active orders
        Map<String, Integer> delayBreakdown = new LinkedHashMap<>();
        for (Order o : orderRepository.findByStatusIn(
                Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY, OrderStatus.PICKED_UP))) {
            var c = delayClassifier.classify(o, now);
            delayBreakdown.merge(c.code(), 1, Integer::sum);
        }

        // Rider map payload
        Map<String, Rider> riderMap = allRiders.stream().collect(Collectors.toMap(Rider::getId, r -> r));
        List<Map<String, Object>> riderPins = onlinePoints.stream().map(p -> {
            Rider r = riderMap.get(p.riderId());
            Map<String, Object> pin = new LinkedHashMap<>();
            pin.put("id", p.riderId());
            pin.put("name", r != null ? r.getName() : "Rider");
            pin.put("lat", p.lat());
            pin.put("lng", p.lng());
            pin.put("online", true);
            pin.put("active_orders", r != null ? r.getActiveOrders() : 0);
            pin.put("capacity", r != null ? r.getCapacity() : 2);
            pin.put("last_seen_at", p.lastSeenAt().toString());
            return pin;
        }).toList();

        List<Map<String, Object>> unassignedList = orderRepository
                .findByStatusAndRiderIdIsNullOrderByReadyAtAsc(OrderStatus.READY).stream()
                .map(o -> Map.<String, Object>of(
                        "id", o.getId(),
                        "total", o.getTotal(),
                        "ready_at", o.getReadyAt() != null ? o.getReadyAt().toString() : "",
                        "delay_reason", o.getDelayReason() != null ? o.getDelayReason() : "DISPATCHING"
                )).toList();

        List<Map<String, Object>> events = eventRepository
                .findAllByOrderByCreatedAtDesc(PageRequest.of(0, 30)).stream()
                .map(e -> {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("id", e.getId());
                    ev.put("event_type", e.getEventType());
                    ev.put("order_id", e.getOrderId());
                    ev.put("rider_id", e.getRiderId());
                    ev.put("severity", e.getSeverity());
                    ev.put("message", e.getMessage());
                    ev.put("created_at", e.getCreatedAt().toString());
                    return ev;
                }).toList();

        List<Map<String, Object>> recentPayments = paymentEventRepository
                .findAllByOrderByReceivedAtDesc(PageRequest.of(0, 15)).stream()
                .map(pe -> Map.<String, Object>of(
                        "event_id", pe.getEventId(),
                        "order_id", pe.getOrderId(),
                        "event_type", pe.getEventType(),
                        "amount", pe.getAmount(),
                        "status", pe.getStatus().name(),
                        "received_at", pe.getReceivedAt().toString()
                )).toList();

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("online_riders", onlineIds.size());
        metrics.put("offline_riders", Math.max(0, allRiders.size() - onlineIds.size()));
        metrics.put("total_riders", allRiders.size());
        metrics.put("active_orders", activeOrders);
        metrics.put("unassigned_ready_orders", unassignedReady);
        metrics.put("delivered_orders", deliveredOrders);
        metrics.put("cancelled_orders", cancelledOrders);
        metrics.put("pending_dispatch_jobs", pendingJobs);
        metrics.put("capacity_utilization_pct", capacityUtilizationPct);
        metrics.put("avg_dispatch_latency_sec", avgDispatchLatencySec);
        metrics.put("offer_acceptance_rate_pct", acceptRate);
        metrics.put("offer_timeout_rate_pct", timeoutRate);
        metrics.put("accepted_offers", acceptedOffers);
        metrics.put("expired_offers", expiredOffers);
        metrics.put("pending_offers", pendingOffers);
        metrics.put("surge_multiplier", surgeScoringService.computeSurgeMultiplier(now));
        metrics.put("active_sse_streams", trackingService.activeConnectionCount());

        return Map.of(
                "metrics", metrics,
                "riders", riderPins,
                "restaurants", restaurantRepository.findAll().stream().map(r -> Map.of(
                        "id", r.getId(), "name", r.getName(), "lat", r.getLat(), "lng", r.getLng()
                )).toList(),
                "unassigned_ready", unassignedList,
                "delay_breakdown", delayBreakdown,
                "recent_payments", recentPayments,
                "timeline", events,
                "generated_at", now.toString()
        );
    }
}
