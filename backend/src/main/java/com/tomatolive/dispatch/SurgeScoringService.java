package com.tomatolive.dispatch;

import com.tomatolive.common.GeoUtils;
import com.tomatolive.config.AppProperties;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderStatus;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.LocationStore;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Bonus: Surge-aware & Route-batching-aware rider scoring.
 * Preserves nearest-rider preference when multiple free riders are available,
 * while computing surge multiplier from live demand/supply ratio and supporting
 * 2-order route batching when a rider has spare capacity and minimal detour.
 */
@Service
public class SurgeScoringService {

    private static final Set<OrderStatus> ACTIVE_RIDER_STATUSES = Set.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final AppProperties props;
    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final LocationStore locationStore;

    public SurgeScoringService(AppProperties props,
                               OrderRepository orderRepository,
                               RestaurantRepository restaurantRepository,
                               LocationStore locationStore) {
        this.props = props;
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.locationStore = locationStore;
    }

    public BigDecimal computeSurgeMultiplier(Instant now) {
        if (!props.dispatch().surgeEnabled()) {
            return new BigDecimal("1.00");
        }
        long waitingReady = orderRepository.countByStatusAndRiderIdIsNull(OrderStatus.READY);
        Instant minSeen = now.minusSeconds(props.location().offlineThresholdSeconds());
        int onlineRiders = Math.max(1, locationStore.countOnline(minSeen));
        double ratio = (double) waitingReady / onlineRiders;

        if (ratio >= 2.0) return new BigDecimal("1.60");
        if (ratio >= 1.2) return new BigDecimal("1.35");
        if (ratio >= 0.7) return new BigDecimal("1.15");
        return new BigDecimal("1.00");
    }

    /**
     * Lower score is better. Returns null if a rider with active orders is not batch-compatible.
     */
    public CandidateScore scoreCandidate(double distanceKm,
                                         String riderId,
                                         int activeOrders,
                                         int capacity,
                                         Order targetOrder,
                                         Restaurant targetRestaurant) {
        if (activeOrders >= capacity) {
            return null;
        }
        if (activeOrders == 0) {
            // Unloaded rider always gets pure distance score (preserves exact nearest-rider invariant)
            return new CandidateScore(distanceKm, false);
        }
        // Rider already carries an order — evaluate bonus route batching
        if (!props.dispatch().batchingEnabled()) {
            return null;
        }
        List<Order> active = orderRepository.findByRiderIdAndStatusInOrderByAssignedAtDesc(riderId, ACTIVE_RIDER_STATUSES);
        if (active.isEmpty()) {
            return new CandidateScore(distanceKm, false);
        }
        Order current = active.get(0);
        Restaurant currentRest = restaurantRepository.findById(current.getRestaurantId()).orElse(null);
        double pickupGapKm = currentRest != null
                ? GeoUtils.haversineKm(currentRest.getLat(), currentRest.getLng(),
                targetRestaurant.getLat(), targetRestaurant.getLng())
                : 0.0;
        double dropoffGapKm = GeoUtils.haversineKm(current.getDeliveryLat(), current.getDeliveryLng(),
                targetOrder.getDeliveryLat(), targetOrder.getDeliveryLng());
        double maxDetour = props.dispatch().batchingDetourKm();
        if (pickupGapKm <= maxDetour && dropoffGapKm <= maxDetour * 1.5) {
            // Prefer idle riders first unless batched rider is significantly closer
            double batchPenalty = 0.8 + (pickupGapKm * 0.35) + (dropoffGapKm * 0.15);
            return new CandidateScore(distanceKm + batchPenalty, true);
        }
        return null;
    }

    public record CandidateScore(double score, boolean batched) {
        public double roundedScore() {
            return BigDecimal.valueOf(score).setScale(3, RoundingMode.HALF_UP).doubleValue();
        }
    }
}
