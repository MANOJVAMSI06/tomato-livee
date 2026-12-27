package com.tomatolive.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.BusinessException;
import com.tomatolive.common.OperationalEvent;
import com.tomatolive.common.OperationalEventRepository;
import com.tomatolive.config.AppProperties;
import com.tomatolive.order.Order;
import com.tomatolive.order.OrderRepository;
import com.tomatolive.order.PaymentStatus;
import com.tomatolive.tracking.TrackingService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

@Service
public class PaymentWebhookService {

    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final OrderRepository orderRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final OperationalEventRepository operationalEventRepository;
    private final TrackingService trackingService;

    public PaymentWebhookService(AppProperties props,
                                 ObjectMapper objectMapper,
                                 OrderRepository orderRepository,
                                 PaymentEventRepository paymentEventRepository,
                                 OperationalEventRepository operationalEventRepository,
                                 TrackingService trackingService) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.orderRepository = orderRepository;
        this.paymentEventRepository = paymentEventRepository;
        this.operationalEventRepository = operationalEventRepository;
        this.trackingService = trackingService;
    }

    /**
     * Verifies HMAC-SHA256("<t>.<rawBody>") using constant-time comparison, checks timestamp skew,
     * prevents replay attacks via unique event_id constraint, and marks payment SUCCEEDED transactionally.
     */
    @Transactional
    public Map<String, Object> processWebhook(String rawBody, String signatureHeader) {
        String secret = props.webhook().secret();
        if (secret == null || secret.isBlank()) {
            throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, "WEBHOOK_MISCONFIGURED",
                    "Webhook secret is not configured.");
        }
        verifySignature(rawBody, signatureHeader, secret);

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook payload is not valid JSON.");
        }

        String eventId = textOrNull(root, "id");
        String eventType = textOrNull(root, "type");
        JsonNode data = root.path("data");
        String orderId = textOrNull(data, "order_id");
        JsonNode amountNode = data.path("amount");

        if (eventId == null || eventType == null || orderId == null || amountNode.isMissingNode() || !amountNode.isNumber()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Payload must contain id, type, data.order_id, and numeric data.amount.");
        }

        // Replay attack detection
        if (paymentEventRepository.existsByEventId(eventId)) {
            throw new BusinessException(HttpStatus.CONFLICT, "WEBHOOK_REPLAY_DETECTED",
                    "Webhook event " + eventId + " has already been processed.");
        }

        BigDecimal amount = amountNode.decimalValue().setScale(2, RoundingMode.HALF_UP);
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                        "Order referenced in payment webhook was not found."));

        if (!"payment.succeeded".equals(eventType)) {
            saveEventIdempotently(eventId, orderId, eventType, amount, PaymentEvent.Status.IGNORED, signatureHeader, rawBody);
            return Map.of("status", "ignored", "event_id", eventId, "order_id", orderId);
        }

        if (order.getTotal().compareTo(amount) != 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PAYMENT_AMOUNT_MISMATCH",
                    "Payment amount " + amount + " does not match order total " + order.getTotal() + ".");
        }

        if (order.getPaymentStatus() == PaymentStatus.SUCCEEDED) {
            saveEventIdempotently(eventId, orderId, eventType, amount, PaymentEvent.Status.PROCESSED, signatureHeader, rawBody);
            return Map.of("status", "already_paid", "event_id", eventId, "order_id", orderId);
        }

        saveEventIdempotently(eventId, orderId, eventType, amount, PaymentEvent.Status.PROCESSED, signatureHeader, rawBody);
        order.markPaymentSucceeded(Instant.now());
        orderRepository.save(order);

        operationalEventRepository.save(OperationalEvent.create("PAYMENT_SUCCEEDED", orderId, null, "INFO",
                "Verified payment webhook " + eventId + " processed for ₹" + amount));

        trackingService.notifyOrderChanged(orderId);

        return Map.of(
                "status", "processed",
                "event_id", eventId,
                "order_id", orderId,
                "payment_status", order.getPaymentStatus().name(),
                "amount", amount
        );
    }

    private void saveEventIdempotently(String eventId, String orderId, String eventType, BigDecimal amount,
                                       PaymentEvent.Status status, String signatureHeader, String rawBody) {
        try {
            paymentEventRepository.saveAndFlush(
                    PaymentEvent.create(eventId, orderId, eventType, amount, status, signatureHeader, rawBody));
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(HttpStatus.CONFLICT, "WEBHOOK_REPLAY_DETECTED",
                    "Webhook event " + eventId + " has already been processed.");
        }
    }

    public void verifySignature(String rawBody, String header, String secret) {
        if (header == null || header.isBlank()) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "MISSING_WEBHOOK_SIGNATURE",
                    "X-Signature header is required.");
        }

        String timestamp = null;
        String providedV1 = null;
        for (String part : header.split(",")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("t=")) {
                timestamp = trimmed.substring(2).trim();
            } else if (trimmed.startsWith("v1=")) {
                providedV1 = trimmed.substring(3).trim();
            }
        }
        if (timestamp == null || providedV1 == null || timestamp.isBlank() || providedV1.isBlank()) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "MALFORMED_WEBHOOK_SIGNATURE",
                    "X-Signature must follow t=<unix_seconds>,v1=<hex_hmac_sha256>.");
        }

        long epochSeconds;
        try {
            epochSeconds = Long.parseLong(timestamp);
        } catch (NumberFormatException ex) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "MALFORMED_WEBHOOK_SIGNATURE",
                    "Webhook timestamp is not a valid unix epoch integer.");
        }

        long nowSeconds = Instant.now().getEpochSecond();
        long skew = Math.abs(nowSeconds - epochSeconds);
        if (skew > props.webhook().maxSkewSeconds()) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "WEBHOOK_TIMESTAMP_EXPIRED",
                    "Webhook signature timestamp is outside the allowed " + props.webhook().maxSkewSeconds() + "s window.");
        }

        String expectedHex = computeHmacSha256Hex(secret, timestamp + "." + rawBody);
        boolean matches = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                providedV1.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_WEBHOOK_SIGNATURE",
                    "Webhook HMAC-SHA256 signature verification failed.");
        }
    }

    public static String computeHmacSha256Hex(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Unable to compute HMAC-SHA256", ex);
        }
    }

    public String signHeader(String rawBody, long unixSeconds) {
        String sig = computeHmacSha256Hex(props.webhook().secret(), unixSeconds + "." + rawBody);
        return "t=" + unixSeconds + ",v1=" + sig;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.path(field);
        if (child.isMissingNode() || child.isNull()) return null;
        String val = child.asText();
        return val == null || val.isBlank() ? null : val.trim();
    }
}
