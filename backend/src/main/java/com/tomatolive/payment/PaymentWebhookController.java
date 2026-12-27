package com.tomatolive.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.common.BusinessException;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
public class PaymentWebhookController {

    private final PaymentWebhookService webhookService;
    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final ObjectMapper objectMapper;

    public PaymentWebhookController(PaymentWebhookService webhookService,
                                    OrderRepository orderRepository,
                                    OrderService orderService,
                                    ObjectMapper objectMapper) {
        this.webhookService = webhookService;
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.objectMapper = objectMapper;
    }

    /**
     * Receives raw request body bytes as String (NO Jackson re-serialization)
     * so HMAC-SHA256 verification checks the exact wire payload.
     */
    @PostMapping("/webhook")
    public Map<String, Object> receiveWebhook(
            @RequestBody String rawBody,
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader) {
        return webhookService.processWebhook(rawBody, signatureHeader);
    }

    /**
     * Authenticated mock checkout trigger used by the web frontend to simulate
     * a payment provider sending a genuine HMAC-SHA256 signed webhook.
     */
    @PostMapping("/simulate-checkout")
    public Map<String, Object> simulateCheckout(@RequestBody SimulatePaymentRequest req,
                                                @AuthenticationPrincipal UserPrincipal principal) throws Exception {
        Order order = orderRepository.findById(req.orderId())
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
        orderService.authorizeOrderRead(order, principal);

        String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String payload = objectMapper.writeValueAsString(Map.of(
                "id", eventId,
                "type", "payment.succeeded",
                "data", Map.of(
                        "order_id", order.getId(),
                        "amount", order.getTotal()
                )
        ));
        String header = webhookService.signHeader(payload, Instant.now().getEpochSecond());
        return webhookService.processWebhook(payload, header);
    }

    public record SimulatePaymentRequest(@JsonProperty("order_id") String orderId) {}
}
