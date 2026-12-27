package com.tomatolive.support;

import com.tomatolive.config.AppProperties;
import com.tomatolive.dispatch.DispatchOffer;
import com.tomatolive.dispatch.DispatchOfferRepository;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderStatus;
import com.tomatolive.order.PaymentStatus;
import com.tomatolive.rider.LocationStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Deterministic delay classifier used by both AI customer support and the ops dashboard.
 * Never invents reasons — derives strictly from real persisted order, payment, offer, and location telemetry.
 */
@Service
public class DelayClassifierService {

    private final DispatchOfferRepository offerRepository;
    private final LocationStore locationStore;
    private final AppProperties props;

    public DelayClassifierService(DispatchOfferRepository offerRepository,
                                  LocationStore locationStore,
                                  AppProperties props) {
        this.offerRepository = offerRepository;
        this.locationStore = locationStore;
        this.props = props;
    }

    public DelayClassification classify(Order order, Instant now) {
        if (order.getStatus() == OrderStatus.DELIVERED) {
            return new DelayClassification("NONE", "Order has been delivered.", false);
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return new DelayClassification("ORDER_CANCELLED",
                    "Order was cancelled" + (order.getCancellationReason() != null ? ": " + order.getCancellationReason() : "."), false);
        }
        if (order.getStatus() == OrderStatus.PLACED && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            return new DelayClassification("AWAITING_PAYMENT",
                    "Waiting for payment confirmation before the restaurant can accept the order.", false);
        }
        if (order.getStatus() == OrderStatus.PLACED) {
            long waitMin = Duration.between(order.getPlacedAt(), now).toMinutes();
            boolean delayed = waitMin >= 5;
            return new DelayClassification(delayed ? "RESTAURANT_ACCEPT_DELAY" : "ON_TRACK",
                    delayed ? "Waiting for restaurant acceptance for " + waitMin + " minutes."
                            : "Order is placed and awaiting restaurant confirmation.", delayed);
        }
        if (order.getStatus() == OrderStatus.ACCEPTED) {
            long prepMin = Duration.between(order.getAcceptedAt() != null ? order.getAcceptedAt() : order.getPlacedAt(), now).toMinutes();
            boolean delayed = prepMin >= 20;
            return new DelayClassification(delayed ? "RESTAURANT_PREP_DELAY" : "ON_TRACK",
                    delayed ? "Restaurant has been preparing your order for " + prepMin + " minutes."
                            : "Restaurant is actively preparing your food (" + prepMin + " min elapsed).", delayed);
        }
        if (order.getStatus() == OrderStatus.READY) {
            if (order.getRiderId() != null) {
                var locOpt = locationStore.getLocation(order.getRiderId());
                boolean online = locOpt.map(p -> p.isOnlineAt(now, props.location().offlineThresholdSeconds())).orElse(false);
                if (!online) {
                    return new DelayClassification("RIDER_OFFLINE",
                            "The assigned rider has not sent a GPS ping in over " + props.location().offlineThresholdSeconds() + " seconds.", true);
                }
                return new DelayClassification("RIDER_HEADING_TO_PICKUP",
                        "Food is ready and the assigned rider is heading to the restaurant for pickup.", false);
            }
            List<DispatchOffer> offers = offerRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
            long expiredCount = offers.stream().filter(o -> o.getStatus() == DispatchOffer.Status.EXPIRED).count();
            boolean hasPending = offers.stream().anyMatch(o -> o.getStatus() == DispatchOffer.Status.PENDING && !o.isExpiredAt(now));
            if (hasPending) {
                return new DelayClassification("AWAITING_RIDER_ACCEPTANCE",
                        "Food is ready; an active delivery offer is awaiting rider acceptance.", expiredCount > 0);
            }
            if (expiredCount > 0) {
                return new DelayClassification("OFFER_TIMEOUT",
                        expiredCount + " previous rider offer(s) timed out after 30s; dispatch is contacting the next nearest rider.", true);
            }
            if ("RIDERS_AT_CAPACITY".equals(order.getDelayReason())) {
                return new DelayClassification("RIDERS_AT_CAPACITY",
                        "Nearby online riders are currently at maximum delivery capacity.", true);
            }
            return new DelayClassification("NO_RIDERS_AVAILABLE",
                    "No online riders are currently available within the dispatch radius; retrying automatically.", true);
        }
        // PICKED_UP
        if (order.getRiderId() != null) {
            var locOpt = locationStore.getLocation(order.getRiderId());
            boolean online = locOpt.map(p -> p.isOnlineAt(now, props.location().offlineThresholdSeconds())).orElse(false);
            if (!online) {
                return new DelayClassification("RIDER_OFFLINE",
                        "Order is picked up, but rider GPS has been silent for over " + props.location().offlineThresholdSeconds() + " seconds.", true);
            }
        }
        return new DelayClassification("DELIVERY_IN_PROGRESS",
                "Order has been picked up and your rider is on the way to your doorstep.", false);
    }

    public record DelayClassification(String code, String explanation, boolean isDelayed) {}
}
