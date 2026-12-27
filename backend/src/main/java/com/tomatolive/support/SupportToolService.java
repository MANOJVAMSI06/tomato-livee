package com.tomatolive.support;

import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.common.BusinessException;
import com.tomatolive.dispatch.DispatchOffer;
import com.tomatolive.dispatch.DispatchOfferRepository;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderService;
import com.tomatolive.order.OrderStatusHistory;
import com.tomatolive.order.OrderStatusHistoryRepository;
import com.tomatolive.rider.LocationStore;
import com.tomatolive.tracking.TrackingService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Authorized read-only backend tools invoked by Gemini function calling (and deterministic fallback).
 * Every single tool strictly enforces caller ownership — never relies on LLM prompt instructions for authz.
 */
@Service
public class SupportToolService {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final DispatchOfferRepository offerRepository;
    private final LocationStore locationStore;
    private final TrackingService trackingService;
    private final DelayClassifierService delayClassifier;
    private final OrderService orderService;

    public SupportToolService(OrderRepository orderRepository,
                              OrderStatusHistoryRepository historyRepository,
                              DispatchOfferRepository offerRepository,
                              LocationStore locationStore,
                              TrackingService trackingService,
                              DelayClassifierService delayClassifier,
                              OrderService orderService) {
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.offerRepository = offerRepository;
        this.locationStore = locationStore;
        this.trackingService = trackingService;
        this.delayClassifier = delayClassifier;
        this.orderService = orderService;
    }

    public Order loadAuthorizedOrder(String orderId, UserPrincipal principal) {
        Order order;
        if (orderId != null && !orderId.isBlank()) {
            order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                            "Order not found."));
            orderService.authorizeOrderRead(order, principal);
        } else {
            if (!principal.isCustomer() && !principal.isAdmin()) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "ORDER_ID_REQUIRED",
                        "Please specify order_id.");
            }
            order = orderRepository.findFirstByCustomerIdOrderByPlacedAtDesc(principal.userId())
                    .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "NO_ORDERS_FOUND",
                            "You have no orders yet."));
        }
        return order;
    }

    public Map<String, Object> executeTool(String toolName, Order order) {
        return switch (toolName) {
            case "get_order_details" -> getOrderDetails(order);
            case "get_order_status_history" -> getOrderStatusHistory(order);
            case "get_dispatch_info" -> getDispatchInfo(order);
            case "get_rider_location" -> getRiderLocation(order);
            case "classify_delay_reason" -> classifyDelayReason(order);
            default -> Map.of("error", "Unknown tool: " + toolName);
        };
    }

    public Map<String, Object> getOrderDetails(Order order) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("order_id", order.getId());
        m.put("status", order.getStatus().name());
        m.put("payment_status", order.getPaymentStatus().name());
        m.put("total", order.getTotal());
        m.put("rider_assigned", order.getRiderId() != null);
        m.put("rider_id", order.getRiderId() != null ? order.getRiderId() : "UNASSIGNED");
        m.put("is_batched", order.isBatched());
        m.put("placed_at", order.getPlacedAt().toString());
        m.put("ready_at", order.getReadyAt() != null ? order.getReadyAt().toString() : null);
        m.put("picked_up_at", order.getPickedUpAt() != null ? order.getPickedUpAt().toString() : null);
        m.put("delivered_at", order.getDeliveredAt() != null ? order.getDeliveredAt().toString() : null);
        return m;
    }

    public Map<String, Object> getOrderStatusHistory(Order order) {
        List<OrderStatusHistory> rows = historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        return Map.of("events", rows.stream().map(h -> Map.of(
                "from", h.getFromStatus() != null ? h.getFromStatus() : "NONE",
                "to", h.getToStatus(),
                "actor_role", h.getActorRole() != null ? h.getActorRole() : "SYSTEM",
                "note", h.getNote() != null ? h.getNote() : "",
                "at", h.getCreatedAt().toString()
        )).toList());
    }

    public Map<String, Object> getDispatchInfo(Order order) {
        List<DispatchOffer> offers = offerRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        long expired = offers.stream().filter(o -> o.getStatus() == DispatchOffer.Status.EXPIRED).count();
        long pending = offers.stream().filter(o -> o.getStatus() == DispatchOffer.Status.PENDING).count();
        long accepted = offers.stream().filter(o -> o.getStatus() == DispatchOffer.Status.ACCEPTED).count();
        return Map.of(
                "total_offers", offers.size(),
                "expired_offers", expired,
                "pending_offers", pending,
                "accepted_offers", accepted,
                "offers", offers.stream().map(o -> Map.of(
                        "offer_id", o.getId(),
                        "status", o.getStatus().name(),
                        "distance_km", o.getDistanceKm(),
                        "expires_at", o.getExpiresAt().toString()
                )).toList()
        );
    }

    public Map<String, Object> getRiderLocation(Order order) {
        if (order.getRiderId() == null) {
            return Map.of("rider_assigned", false, "message", "No rider is currently assigned to this order.");
        }
        var snap = trackingService.buildSnapshot(order.getId());
        var locOpt = locationStore.getLocation(order.getRiderId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rider_assigned", true);
        out.put("rider_id", order.getRiderId());
        out.put("rider_online", snap.riderOnline());
        out.put("rider_lat", locOpt.map(LocationStore.RiderLocationPoint::lat).orElse(null));
        out.put("rider_lng", locOpt.map(LocationStore.RiderLocationPoint::lng).orElse(null));
        out.put("last_seen_at", locOpt.map(p -> p.lastSeenAt().toString()).orElse(null));
        out.put("distance_remaining_km", snap.distanceRemainingKm());
        out.put("eta_minutes", snap.etaMinutes());
        out.put("eta_method", snap.etaMethod());
        return out;
    }

    public Map<String, Object> classifyDelayReason(Order order) {
        var c = delayClassifier.classify(order, Instant.now());
        return Map.of(
                "delay_code", c.code(),
                "is_delayed", c.isDelayed(),
                "explanation", c.explanation()
        );
    }
}
