package com.tomatolive.tracking;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.common.GeoUtils;
import com.tomatolive.config.AppProperties;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderStatus;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.LocationStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class TrackingService {

    private static final Logger log = LoggerFactory.getLogger(TrackingService.class);
    private static final long SSE_TIMEOUT_MS = 10 * 60 * 1000L; // 10 minutes with auto-reconnect
    private static final Set<OrderStatus> ACTIVE_TRACK_STATUSES =
            Set.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final Map<String, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();
    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final LocationStore locationStore;
    private final AppProperties props;

    public TrackingService(OrderRepository orderRepository,
                           RestaurantRepository restaurantRepository,
                           LocationStore locationStore,
                           AppProperties props) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.locationStore = locationStore;
        this.props = props;
    }

    public SseEmitter subscribe(String orderId) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emittersByOrder.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> removeEmitter(orderId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        // Immediately push current real snapshot on connect
        try {
            TrackingEvent snapshot = buildSnapshot(orderId);
            emitter.send(SseEmitter.event().name("tracking").data(snapshot));
        } catch (Exception ex) {
            cleanup.run();
        }
        return emitter;
    }

    public void notifyOrderChanged(String orderId) {
        List<SseEmitter> list = emittersByOrder.get(orderId);
        if (list == null || list.isEmpty()) {
            return;
        }
        try {
            TrackingEvent event = buildSnapshot(orderId);
            broadcast(orderId, "tracking", event);
        } catch (Exception ex) {
            log.debug("Failed to broadcast tracking update for order {}: {}", orderId, ex.getMessage());
        }
    }

    public void notifyRiderMoved(String riderId) {
        if (emittersByOrder.isEmpty()) {
            return;
        }
        List<Order> activeOrders = orderRepository.findByRiderIdAndStatusInOrderByAssignedAtDesc(
                riderId, ACTIVE_TRACK_STATUSES);
        for (Order order : activeOrders) {
            if (emittersByOrder.containsKey(order.getId())) {
                notifyOrderChanged(order.getId());
            }
        }
    }

    public TrackingEvent buildSnapshot(String orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        Restaurant rest = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        double restLat = rest != null ? rest.getLat() : order.getDeliveryLat();
        double restLng = rest != null ? rest.getLng() : order.getDeliveryLng();

        Double riderLat = null;
        Double riderLng = null;
        boolean riderOnline = false;
        Instant lastSeen = null;
        Instant now = Instant.now();

        if (order.getRiderId() != null) {
            var pointOpt = locationStore.getLocation(order.getRiderId());
            if (pointOpt.isPresent()) {
                var p = pointOpt.get();
                riderLat = p.lat();
                riderLng = p.lng();
                riderOnline = p.isOnlineAt(now, props.location().offlineThresholdSeconds());
                lastSeen = p.lastSeenAt();
            }
        }

        double speedKmh = props.location().defaultSpeedKmh();
        double distanceKm;
        long etaSeconds;
        String etaMethod = "HAVERSINE_STRAIGHT_LINE_ESTIMATE";

        if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
            distanceKm = 0.0;
            etaSeconds = 0L;
        } else if (order.getStatus() == OrderStatus.PICKED_UP && riderLat != null && riderLng != null) {
            distanceKm = GeoUtils.haversineKm(riderLat, riderLng, order.getDeliveryLat(), order.getDeliveryLng());
            etaSeconds = GeoUtils.estimateEtaSeconds(distanceKm, speedKmh);
        } else if (order.getStatus() == OrderStatus.READY && riderLat != null && riderLng != null) {
            double toRest = GeoUtils.haversineKm(riderLat, riderLng, restLat, restLng);
            double restToCust = GeoUtils.haversineKm(restLat, restLng, order.getDeliveryLat(), order.getDeliveryLng());
            distanceKm = Math.round((toRest + restToCust) * 1000.0) / 1000.0;
            etaSeconds = GeoUtils.estimateEtaSeconds(distanceKm, speedKmh) + 90L; // pickup buffer
        } else {
            distanceKm = GeoUtils.haversineKm(restLat, restLng, order.getDeliveryLat(), order.getDeliveryLng());
            int prepMins = rest != null ? rest.getAvgPrepMinutes() : 15;
            etaSeconds = (order.getStatus() == OrderStatus.READY ? 120L : prepMins * 60L)
                    + GeoUtils.estimateEtaSeconds(distanceKm, speedKmh);
        }

        int etaMinutes = etaSeconds == 0 ? 0 : (int) Math.ceil(etaSeconds / 60.0);

        return new TrackingEvent(
                order.getId(),
                order.getStatus().name(),
                order.getPaymentStatus().name(),
                order.getRiderId(),
                riderLat,
                riderLng,
                riderOnline,
                lastSeen,
                restLat,
                restLng,
                order.getDeliveryLat(),
                order.getDeliveryLng(),
                distanceKm,
                etaSeconds,
                etaMinutes,
                etaMethod,
                order.isBatched(),
                order.getDelayReason(),
                now
        );
    }

    @Scheduled(fixedDelay = 15_000L)
    public void sendHeartbeats() {
        for (Map.Entry<String, CopyOnWriteArrayList<SseEmitter>> entry : emittersByOrder.entrySet()) {
            String orderId = entry.getKey();
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event().name("heartbeat").data(Map.of("ts", Instant.now().toString())));
                } catch (IOException | IllegalStateException ex) {
                    removeEmitter(orderId, emitter);
                }
            }
        }
    }

    private void broadcast(String orderId, String eventName, Object payload) {
        List<SseEmitter> list = emittersByOrder.get(orderId);
        if (list == null) return;
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(payload));
            } catch (IOException | IllegalStateException ex) {
                removeEmitter(orderId, emitter);
            }
        }
    }

    private void removeEmitter(String orderId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.get(orderId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emittersByOrder.remove(orderId, list);
            }
        }
    }

    public int activeConnectionCount() {
        return emittersByOrder.values().stream().mapToInt(List::size).sum();
    }

    public record TrackingEvent(
            @JsonProperty("order_id") String orderId,
            String status,
            @JsonProperty("payment_status") String paymentStatus,
            @JsonProperty("rider_id") String riderId,
            @JsonProperty("rider_lat") Double riderLat,
            @JsonProperty("rider_lng") Double riderLng,
            @JsonProperty("rider_online") boolean riderOnline,
            @JsonProperty("last_seen_at") Instant lastSeenAt,
            @JsonProperty("restaurant_lat") double restaurantLat,
            @JsonProperty("restaurant_lng") double restaurantLng,
            @JsonProperty("delivery_lat") double deliveryLat,
            @JsonProperty("delivery_lng") double deliveryLng,
            @JsonProperty("distance_remaining_km") double distanceRemainingKm,
            @JsonProperty("eta_seconds") long etaSeconds,
            @JsonProperty("eta_minutes") int etaMinutes,
            @JsonProperty("eta_method") String etaMethod,
            @JsonProperty("is_batched") boolean batched,
            @JsonProperty("delay_reason") String delayReason,
            Instant timestamp
    ) {}
}
