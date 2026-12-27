package com.tomatolive.order;

import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.common.BusinessException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderService.OrderResponse> createOrder(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OrderService.CreateOrderRequest req) {
        if (req.restaurantId() == null || req.restaurantId().isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "restaurant_id is required.");
        }
        var outcome = orderService.createOrder(principal, idempotencyKey, req);
        var builder = ResponseEntity.status(outcome.replayed() ? HttpStatus.OK : HttpStatus.CREATED);
        if (outcome.replayed()) {
            builder.header("X-Idempotent-Replay", "true");
        }
        return builder.body(outcome.order());
    }

    @GetMapping
    public List<OrderService.OrderResponse> listOrders(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(defaultValue = "30") int limit) {
        return orderService.listOrdersForPrincipal(principal, limit);
    }

    @GetMapping("/{id}")
    public OrderService.OrderResponse getOrder(@PathVariable String id,
                                               @AuthenticationPrincipal UserPrincipal principal) {
        return orderService.getOrderForPrincipal(id, principal);
    }

    @PostMapping("/{id}/status")
    public OrderService.OrderResponse updateStatus(@PathVariable String id,
                                                   @RequestBody OrderService.StatusUpdateRequest req,
                                                   @AuthenticationPrincipal UserPrincipal principal) {
        if (req.status() == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "status is required.");
        }
        return orderService.transitionStatus(id, req, principal);
    }
}
