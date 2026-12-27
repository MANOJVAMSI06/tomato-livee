package com.tomatolive.tracking;

import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.common.BusinessException;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/orders")
public class TrackingController {

    private final TrackingService trackingService;
    private final OrderRepository orderRepository;
    private final OrderService orderService;

    public TrackingController(TrackingService trackingService,
                              OrderRepository orderRepository,
                              OrderService orderService) {
        this.trackingService = trackingService;
        this.orderRepository = orderRepository;
        this.orderService = orderService;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter trackOrder(@PathVariable String id,
                                 @AuthenticationPrincipal UserPrincipal principal) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
        orderService.authorizeOrderRead(order, principal);
        return trackingService.subscribe(id);
    }
}
