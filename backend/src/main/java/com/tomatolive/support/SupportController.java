package com.tomatolive.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.common.BusinessException;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService supportService;
    private final DelayClassifierService delayClassifier;
    private final OrderRepository orderRepository;

    public SupportController(SupportService supportService,
                             DelayClassifierService delayClassifier,
                             OrderRepository orderRepository) {
        this.supportService = supportService;
        this.delayClassifier = delayClassifier;
        this.orderRepository = orderRepository;
    }

    @PostMapping("/ask")
    public SupportService.SupportResponse ask(@Valid @RequestBody AskRequest req,
                                              @AuthenticationPrincipal UserPrincipal principal) {
        return supportService.ask(req.question(), req.orderId(), principal);
    }

    @GetMapping("/delays")
    public Map<String, Object> classifyActiveDelays(@AuthenticationPrincipal UserPrincipal principal) {
        if (!principal.isAdmin()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Admin access required.");
        }
        Instant now = Instant.now();
        List<Order> active = orderRepository.findByStatusIn(
                Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY, OrderStatus.PICKED_UP));
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<Map<String, Object>> delayedOrders = new java.util.ArrayList<>();
        for (Order o : active) {
            var c = delayClassifier.classify(o, now);
            counts.merge(c.code(), 1, Integer::sum);
            if (c.isDelayed()) {
                delayedOrders.add(Map.of(
                        "order_id", o.getId(),
                        "status", o.getStatus().name(),
                        "delay_code", c.code(),
                        "explanation", c.explanation()
                ));
            }
        }
        return Map.of("counts", counts, "delayed_orders", delayedOrders, "checked_at", now.toString());
    }

    public record AskRequest(
            @NotBlank String question,
            @JsonProperty("order_id") @JsonAlias("orderId") String orderId
    ) {}
}
