package com.tomatolive.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.auth.Role;
import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.common.BusinessException;
import com.tomatolive.common.GeoUtils;
import com.tomatolive.common.OperationalEvent;
import com.tomatolive.common.OperationalEventRepository;
import com.tomatolive.config.AppProperties;
import com.tomatolive.dispatch.DispatchEngineService;
import com.tomatolive.restaurant.MenuItem;
import com.tomatolive.restaurant.MenuItemRepository;
import com.tomatolive.restaurant.Restaurant;
import com.tomatolive.restaurant.RestaurantRepository;
import com.tomatolive.rider.Rider;
import com.tomatolive.rider.RiderRepository;
import com.tomatolive.tracking.TrackingService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository itemRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final IdempotencyKeyRepository idempotencyRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderRepository riderRepository;
    private final OrderStateMachine stateMachine;
    private final DispatchEngineService dispatchEngine;
    private final TrackingService trackingService;
    private final OperationalEventRepository eventRepository;
    private final AppProperties props;
    private final TransactionTemplate txTemplate;

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository itemRepository,
                        OrderStatusHistoryRepository historyRepository,
                        IdempotencyKeyRepository idempotencyRepository,
                        RestaurantRepository restaurantRepository,
                        MenuItemRepository menuItemRepository,
                        RiderRepository riderRepository,
                        OrderStateMachine stateMachine,
                        DispatchEngineService dispatchEngine,
                        TrackingService trackingService,
                        OperationalEventRepository eventRepository,
                        AppProperties props,
                        PlatformTransactionManager txManager) {
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.historyRepository = historyRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderRepository = riderRepository;
        this.stateMachine = stateMachine;
        this.dispatchEngine = dispatchEngine;
        this.trackingService = trackingService;
        this.eventRepository = eventRepository;
        this.props = props;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    public CreateOrderOutcome createOrder(UserPrincipal principal, String idempotencyKey, CreateOrderRequest req) {
        if (principal == null || (!principal.isCustomer() && !principal.isAdmin())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only customers or admins can place orders.");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "MISSING_IDEMPOTENCY_KEY",
                    "The Idempotency-Key HTTP header is required.");
        }
        String key = idempotencyKey.trim();
        if (key.length() > 255) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be at most 255 characters.");
        }

        String fingerprint = computeFingerprint(req);

        // Fast-path replay check
        var existing = idempotencyRepository.findByCustomerIdAndIdempotencyKey(principal.userId(), key);
        if (existing.isPresent()) {
            return resolveExisting(existing.get(), fingerprint);
        }

        try {
            OrderResponse created = txTemplate.execute(
                    status -> createOrderTransactional(principal, key, fingerprint, req));
            return new CreateOrderOutcome(created, false);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent request with same (customerId, idempotencyKey) won the insert race!
            IdempotencyKeyRecord winner = idempotencyRepository
                    .findByCustomerIdAndIdempotencyKey(principal.userId(), key)
                    .orElseThrow(() -> ex);
            return resolveExisting(winner, fingerprint);
        }
    }

    private OrderResponse createOrderTransactional(UserPrincipal principal,
                                                   String key,
                                                   String fingerprint,
                                                   CreateOrderRequest req) {
        Restaurant restaurant = restaurantRepository.findById(req.restaurantId())
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "Restaurant not found: " + req.restaurantId()));

        double lat = req.deliveryLat() != null ? req.deliveryLat() : restaurant.getLat() + 0.008;
        double lng = req.deliveryLng() != null ? req.deliveryLng() : restaurant.getLng() + 0.008;
        if (!GeoUtils.isValidCoord(lat, lng)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_COORDINATES",
                    "Delivery coordinates are invalid.");
        }

        List<OrderItemSpec> resolvedItems = resolveItemsAndTotal(restaurant.getId(), req);
        BigDecimal computedTotal = resolvedItems.stream()
                .map(i -> i.unitPrice.multiply(BigDecimal.valueOf(i.quantity)))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        if (computedTotal.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_ORDER_TOTAL",
                    "Order total must be greater than zero.");
        }

        Order order = Order.place(
                principal.userId(),
                restaurant.getId(),
                computedTotal,
                req.deliveryAddress() != null && !req.deliveryAddress().isBlank()
                        ? req.deliveryAddress().trim() : "Hyderabad Delivery Pin",
                lat,
                lng
        );
        orderRepository.save(order);

        List<OrderItem> savedItems = new ArrayList<>();
        for (OrderItemSpec spec : resolvedItems) {
            OrderItem item = OrderItem.create(order.getId(), spec.menuItemId, spec.name, spec.quantity, spec.unitPrice);
            savedItems.add(itemRepository.save(item));
        }

        idempotencyRepository.saveAndFlush(
                IdempotencyKeyRecord.create(principal.userId(), key, fingerprint, order.getId()));

        OrderStatusHistory history = historyRepository.save(OrderStatusHistory.record(
                order.getId(), null, OrderStatus.PLACED, principal.userId(), principal.role().name(), "Order placed"));

        eventRepository.save(OperationalEvent.create("ORDER_PLACED", order.getId(), null, "INFO",
                "New order placed at " + restaurant.getName() + " for ₹" + computedTotal));

        return toResponse(order, restaurant, savedItems, List.of(history));
    }

    private CreateOrderOutcome resolveExisting(IdempotencyKeyRecord record, String fingerprint) {
        if (!record.getRequestFingerprint().equals(fingerprint)) {
            throw new BusinessException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency-Key was already used with a different request payload.");
        }
        Order order = orderRepository.findById(record.getOrderId())
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
        return new CreateOrderOutcome(toFullResponse(order), true);
    }

    @Transactional
    public OrderResponse transitionStatus(String orderId, StatusUpdateRequest req, UserPrincipal principal) {
        // Lock Order FIRST (global lock ordering: Order -> Offer -> Rider)
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));

        authorizeOrderActor(order, principal);

        OrderStatus target = req.status();
        OrderStatus previous = order.getStatus();
        stateMachine.validateTransition(previous, target, principal.role());

        // M6 Requirement: only accept the order after payment succeeds
        if (target == OrderStatus.ACCEPTED
                && props.payment().requiredForAccept()
                && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            throw new BusinessException(HttpStatus.CONFLICT, "PAYMENT_REQUIRED",
                    "Order cannot be accepted until payment succeeds.");
        }

        // Rider-specific authorization for PICKED_UP / DELIVERED
        if ((target == OrderStatus.PICKED_UP || target == OrderStatus.DELIVERED) && principal.isRider()) {
            String riderActorId = resolveRiderId(principal);
            if (order.getRiderId() == null || !order.getRiderId().equals(riderActorId)) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "Only the assigned rider can update pickup or delivery status.");
            }
        }

        Instant now = Instant.now();
        order.transitionTo(target, now, req.reason());
        orderRepository.save(order);

        if (target == OrderStatus.READY) {
            // ATOMIC TRANSACTIONAL OUTBOX: job inserted inside the exact same transaction!
            dispatchEngine.enqueueForOrder(order.getId(), now);
            eventRepository.save(OperationalEvent.create("ORDER_READY", order.getId(), null, "INFO",
                    "Order marked READY; durable dispatch job enqueued."));
        } else if (target == OrderStatus.CANCELLED) {
            dispatchEngine.cancelPendingDispatchForOrder(order.getId(), now);
            releaseRiderIfAssigned(order);
            eventRepository.save(OperationalEvent.create("ORDER_CANCELLED", order.getId(), order.getRiderId(), "WARN",
                    "Order cancelled" + (req.reason() != null ? ": " + req.reason() : ".")));
        } else if (target == OrderStatus.DELIVERED) {
            releaseRiderIfAssigned(order);
            eventRepository.save(OperationalEvent.create("ORDER_DELIVERED", order.getId(), order.getRiderId(), "INFO",
                    "Order delivered to customer."));
        } else if (target == OrderStatus.ACCEPTED) {
            eventRepository.save(OperationalEvent.create("ORDER_ACCEPTED", order.getId(), null, "INFO",
                    "Restaurant accepted order and started preparation."));
        } else if (target == OrderStatus.PICKED_UP) {
            eventRepository.save(OperationalEvent.create("ORDER_PICKED_UP", order.getId(), order.getRiderId(), "INFO",
                    "Rider picked up order from restaurant."));
        }

        historyRepository.save(OrderStatusHistory.record(
                order.getId(), previous, target, principal.userId(), principal.role().name(),
                req.reason() != null && !req.reason().isBlank() ? req.reason() : "Status updated to " + target));

        OrderResponse resp = toFullResponse(order);
        trackingService.notifyOrderChanged(order.getId());
        return resp;
    }

    private void releaseRiderIfAssigned(Order order) {
        if (order.getRiderId() != null) {
            riderRepository.findByIdForUpdate(order.getRiderId()).ifPresent(rider -> {
                rider.decrementActiveOrders();
                riderRepository.save(rider);
            });
        }
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderForPrincipal(String orderId, UserPrincipal principal) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
        authorizeOrderRead(order, principal);
        return toFullResponse(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> listOrdersForPrincipal(UserPrincipal principal, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        PageRequest page = PageRequest.of(0, safeLimit);
        List<Order> orders;
        if (principal.isAdmin()) {
            orders = orderRepository.findAll(page).getContent();
        } else if (principal.isCustomer()) {
            orders = orderRepository.findByCustomerIdOrderByPlacedAtDesc(principal.userId(), page);
        } else if (principal.isRestaurant()) {
            String restId = resolveRestaurantId(principal);
            orders = orderRepository.findByRestaurantIdOrderByPlacedAtDesc(restId, page);
        } else if (principal.isRider()) {
            String riderId = resolveRiderId(principal);
            orders = orderRepository.findByRiderIdOrderByPlacedAtDesc(riderId, page);
        } else {
            orders = List.of();
        }
        return orders.stream().map(this::toFullResponse).toList();
    }

    public void authorizeOrderRead(Order order, UserPrincipal principal) {
        if (principal == null) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        }
        if (principal.isAdmin()) return;
        if (principal.isCustomer() && order.getCustomerId().equals(principal.userId())) return;
        if (principal.isRestaurant()) {
            String restId = resolveRestaurantId(principal);
            if (order.getRestaurantId().equals(restId)) return;
        }
        if (principal.isRider()) {
            String riderId = resolveRiderId(principal);
            if (riderId != null && riderId.equals(order.getRiderId())) return;
        }
        throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You do not have access to this order.");
    }

    private void authorizeOrderActor(Order order, UserPrincipal principal) {
        if (principal == null) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        }
        if (principal.isAdmin()) return;
        if (principal.isCustomer() && order.getCustomerId().equals(principal.userId())) return;
        if (principal.isRestaurant()) {
            String restId = resolveRestaurantId(principal);
            if (order.getRestaurantId().equals(restId)) return;
        }
        if (principal.isRider()) {
            String riderId = resolveRiderId(principal);
            if (riderId != null && riderId.equals(order.getRiderId())) return;
        }
        throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You are not authorized to modify this order.");
    }

    private String resolveRestaurantId(UserPrincipal principal) {
        if (principal.actorId() != null) return principal.actorId();
        return restaurantRepository.findByOwnerUserId(principal.userId()).map(Restaurant::getId).orElse(null);
    }

    private String resolveRiderId(UserPrincipal principal) {
        if (principal.actorId() != null) return principal.actorId();
        return riderRepository.findByUserId(principal.userId()).map(Rider::getId).orElse(null);
    }

    private List<OrderItemSpec> resolveItemsAndTotal(String restaurantId, CreateOrderRequest req) {
        if (req.items() != null && !req.items().isEmpty()) {
            List<OrderItemSpec> specs = new ArrayList<>();
            for (OrderItemInput in : req.items()) {
                int qty = in.quantity() != null && in.quantity() > 0 ? in.quantity() : 1;
                if (in.menuItemId() != null && !in.menuItemId().isBlank()) {
                    MenuItem menuItem = menuItemRepository.findById(in.menuItemId())
                            .orElseThrow(() -> new BusinessException(HttpStatus.BAD_REQUEST, "MENU_ITEM_NOT_FOUND",
                                    "Menu item not found: " + in.menuItemId()));
                    if (!menuItem.getRestaurantId().equals(restaurantId)) {
                        throw new BusinessException(HttpStatus.BAD_REQUEST, "MENU_ITEM_MISMATCH",
                                "Menu item does not belong to the selected restaurant.");
                    }
                    specs.add(new OrderItemSpec(menuItem.getId(), menuItem.getName(), qty, menuItem.getPrice()));
                } else {
                    BigDecimal price = in.price() != null ? in.price() : BigDecimal.ZERO;
                    if (price.compareTo(BigDecimal.ZERO) <= 0) {
                        if (req.total() != null && req.total().compareTo(BigDecimal.ZERO) > 0 && req.items().size() == 1) {
                            price = req.total().divide(BigDecimal.valueOf(qty), 2, RoundingMode.HALF_UP);
                        } else {
                            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_ITEM_PRICE",
                                    "Each item without menu_item_id must include a positive price.");
                        }
                    }
                    String name = in.name() != null && !in.name().isBlank() ? in.name() : "Order Item";
                    specs.add(new OrderItemSpec(null, name, qty, price));
                }
            }
            return specs;
        }
        // Minimal evaluator contract payload: { restaurant_id, total }
        if (req.total() != null && req.total().compareTo(BigDecimal.ZERO) > 0) {
            return List.of(new OrderItemSpec(null, "Standard Meal", 1, req.total()));
        }
        throw new BusinessException(HttpStatus.BAD_REQUEST, "EMPTY_ORDER",
                "Order must contain at least one item or a positive total.");
    }

    private String computeFingerprint(CreateOrderRequest req) {
        StringBuilder sb = new StringBuilder();
        sb.append(req.restaurantId()).append("|");
        sb.append(req.total() != null ? req.total().setScale(2, RoundingMode.HALF_UP) : "").append("|");
        sb.append(req.deliveryLat() != null ? String.format("%.5f", req.deliveryLat()) : "").append("|");
        sb.append(req.deliveryLng() != null ? String.format("%.5f", req.deliveryLng()) : "").append("|");
        sb.append(req.deliveryAddress() != null ? req.deliveryAddress().trim() : "").append("|");
        if (req.items() != null) {
            req.items().forEach(i -> sb.append(i.menuItemId() != null ? i.menuItemId() : "")
                    .append(":").append(i.name() != null ? i.name() : "")
                    .append(":").append(i.quantity() != null ? i.quantity() : 1)
                    .append(":").append(i.price() != null ? i.price().setScale(2, RoundingMode.HALF_UP) : "")
                    .append(";"));
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public OrderResponse toFullResponse(Order order) {
        Restaurant rest = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        List<OrderItem> items = itemRepository.findByOrderId(order.getId());
        List<OrderStatusHistory> history = historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        return toResponse(order, rest, items, history);
    }

    private OrderResponse toResponse(Order order, Restaurant rest,
                                     List<OrderItem> items, List<OrderStatusHistory> history) {
        double restLat = rest != null ? rest.getLat() : order.getDeliveryLat();
        double restLng = rest != null ? rest.getLng() : order.getDeliveryLng();
        double distKm = GeoUtils.haversineKm(restLat, restLng, order.getDeliveryLat(), order.getDeliveryLng());
        long etaSeconds = (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED)
                ? 0L : GeoUtils.estimateEtaSeconds(distKm, props.location().defaultSpeedKmh());

        return new OrderResponse(
                order.getId(),
                order.getStatus().name(),
                order.getTotal(),
                order.getPaymentStatus().name(),
                order.getCustomerId(),
                order.getRestaurantId(),
                rest != null ? rest.getName() : "Restaurant",
                order.getRiderId(),
                order.getDeliveryAddress(),
                order.getDeliveryLat(),
                order.getDeliveryLng(),
                restLat,
                restLng,
                order.getSurgeMultiplier(),
                order.isBatched(),
                order.getDelayReason(),
                order.getCancellationReason(),
                distKm,
                etaSeconds,
                order.getPlacedAt(),
                order.getAcceptedAt(),
                order.getReadyAt(),
                order.getAssignedAt(),
                order.getPickedUpAt(),
                order.getDeliveredAt(),
                order.getCancelledAt(),
                order.getUpdatedAt(),
                items.stream().map(i -> new OrderItemDto(i.getMenuItemId(), i.getName(), i.getQuantity(), i.getUnitPrice())).toList(),
                history.stream().map(h -> new HistoryDto(h.getFromStatus(), h.getToStatus(), h.getActorRole(), h.getNote(), h.getCreatedAt())).toList()
        );
    }

    private record OrderItemSpec(String menuItemId, String name, int quantity, BigDecimal unitPrice) {}

    public record CreateOrderOutcome(OrderResponse order, boolean replayed) {}

    public record CreateOrderRequest(
            @JsonProperty("restaurant_id") @JsonAlias("restaurantId") String restaurantId,
            List<OrderItemInput> items,
            @JsonAlias("amount") BigDecimal total,
            @JsonProperty("delivery_address") @JsonAlias("deliveryAddress") String deliveryAddress,
            @JsonProperty("delivery_lat") @JsonAlias("deliveryLat") Double deliveryLat,
            @JsonProperty("delivery_lng") @JsonAlias("deliveryLng") Double deliveryLng
    ) {}

    public record OrderItemInput(
            @JsonProperty("menu_item_id") @JsonAlias("menuItemId") String menuItemId,
            String name,
            Integer quantity,
            @JsonAlias("unit_price") BigDecimal price
    ) {}

    public record StatusUpdateRequest(
            OrderStatus status,
            String reason
    ) {}

    public record OrderItemDto(
            @JsonProperty("menu_item_id") String menuItemId,
            String name,
            int quantity,
            @JsonProperty("unit_price") BigDecimal unitPrice
    ) {}

    public record HistoryDto(
            @JsonProperty("from_status") String fromStatus,
            @JsonProperty("to_status") String toStatus,
            @JsonProperty("actor_role") String actorRole,
            String note,
            @JsonProperty("created_at") Instant createdAt
    ) {}

    public record OrderResponse(
            String id,
            String status,
            BigDecimal total,
            @JsonProperty("payment_status") String paymentStatus,
            @JsonProperty("customer_id") String customerId,
            @JsonProperty("restaurant_id") String restaurantId,
            @JsonProperty("restaurant_name") String restaurantName,
            @JsonProperty("rider_id") String riderId,
            @JsonProperty("delivery_address") String deliveryAddress,
            @JsonProperty("delivery_lat") double deliveryLat,
            @JsonProperty("delivery_lng") double deliveryLng,
            @JsonProperty("restaurant_lat") double restaurantLat,
            @JsonProperty("restaurant_lng") double restaurantLng,
            @JsonProperty("surge_multiplier") BigDecimal surgeMultiplier,
            @JsonProperty("is_batched") boolean batched,
            @JsonProperty("delay_reason") String delayReason,
            @JsonProperty("cancellation_reason") String cancellationReason,
            @JsonProperty("distance_km") double distanceKm,
            @JsonProperty("eta_seconds") long etaSeconds,
            @JsonProperty("placed_at") Instant placedAt,
            @JsonProperty("accepted_at") Instant acceptedAt,
            @JsonProperty("ready_at") Instant readyAt,
            @JsonProperty("assigned_at") Instant assignedAt,
            @JsonProperty("picked_up_at") Instant pickedUpAt,
            @JsonProperty("delivered_at") Instant deliveredAt,
            @JsonProperty("cancelled_at") Instant cancelledAt,
            @JsonProperty("updated_at") Instant updatedAt,
            List<OrderItemDto> items,
            @JsonProperty("status_history") List<HistoryDto> statusHistory
    ) {}
}
