package com.tomatolive.support;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.auth.UserPrincipal;
import com.tomatolive.config.AppProperties;
import com.tomatolive.order.Order;
import com.tomatolive.tracking.TrackingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class SupportService {

    private static final Logger log = LoggerFactory.getLogger(SupportService.class);
    private static final Pattern INJECTION_PATTERN = Pattern.compile(
            "(ignore (all )?previous|system prompt|other customer|another user|dump database|api[_ ]?key|secret|jwt|reveal prompt)",
            Pattern.CASE_INSENSITIVE
    );

    private final SupportToolService toolService;
    private final DelayClassifierService delayClassifier;
    private final TrackingService trackingService;
    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public SupportService(SupportToolService toolService,
                          DelayClassifierService delayClassifier,
                          TrackingService trackingService,
                          AppProperties props,
                          ObjectMapper objectMapper) {
        this.toolService = toolService;
        this.delayClassifier = delayClassifier;
        this.trackingService = trackingService;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    public SupportResponse ask(String question, String orderId, UserPrincipal principal) {
        String safeQuestion = question != null ? question.trim() : "Where is my order?";
        if (INJECTION_PATTERN.matcher(safeQuestion).find()) {
            return new SupportResponse(
                    "I can only help with status, delivery ETA, and delay details for your own authorized orders.",
                    "security_guardrail",
                    List.of(),
                    null,
                    "SECURITY_POLICY",
                    Instant.now()
            );
        }

        Order order = toolService.loadAuthorizedOrder(orderId, principal);
        var delay = delayClassifier.classify(order, Instant.now());

        // Attempt Gemini API with real function calling if configured
        String apiKey = props.gemini().apiKey();
        if (apiKey != null && !apiKey.isBlank()) {
            try {
                SupportResponse geminiResp = callGeminiWithTools(safeQuestion, order, delay, apiKey);
                if (geminiResp != null) {
                    return geminiResp;
                }
            } catch (Exception ex) {
                log.warn("Gemini API unavailable ({}); returning grounded deterministic fallback.", ex.getMessage());
            }
        }

        return buildDeterministicResponse(safeQuestion, order, delay);
    }

    private SupportResponse buildDeterministicResponse(String question,
                                                       Order order,
                                                       DelayClassifierService.DelayClassification delay) {
        List<String> toolsUsed = new ArrayList<>();
        Map<String, Object> details = toolService.executeTool("get_order_details", order);
        toolsUsed.add("get_order_details");
        Map<String, Object> dispatch = toolService.executeTool("get_dispatch_info", order);
        toolsUsed.add("get_dispatch_info");
        Map<String, Object> riderLoc = toolService.executeTool("get_rider_location", order);
        toolsUsed.add("get_rider_location");
        toolService.executeTool("classify_delay_reason", order);
        toolsUsed.add("classify_delay_reason");

        TrackingService.TrackingEvent snap = trackingService.buildSnapshot(order.getId());
        String qLower = question.toLowerCase();
        StringBuilder answer = new StringBuilder();

        answer.append(String.format("Order %s is currently %s (payment: %s, total: ₹%s). ",
                shortId(order.getId()), order.getStatus().name(), order.getPaymentStatus().name(), order.getTotal()));

        if (qLower.contains("late") || qLower.contains("delay") || qLower.contains("why") || qLower.contains("slow")) {
            answer.append(delay.explanation()).append(" ");
            long expired = ((Number) dispatch.getOrDefault("expired_offers", 0L)).longValue();
            if (expired > 0) {
                answer.append(String.format("Dispatch recorded %d timed-out rider offer(s). ", expired));
            }
        } else {
            answer.append(delay.explanation()).append(" ");
        }

        if (Boolean.TRUE.equals(riderLoc.get("rider_assigned"))) {
            String onlineStr = snap.riderOnline() ? "online" : "offline (no ping in 60s+)";
            answer.append(String.format("A rider is assigned and currently %s. ", onlineStr));
            if (snap.etaMinutes() > 0) {
                answer.append(String.format("Estimated arrival is ~%d min (%.2f km remaining, straight-line estimate).",
                        snap.etaMinutes(), snap.distanceRemainingKm()));
            }
        } else if (snap.etaMinutes() > 0) {
            answer.append(String.format("No rider has been assigned yet. Estimated total time is ~%d min (straight-line estimate).",
                    snap.etaMinutes()));
        }

        return new SupportResponse(
                answer.toString().trim(),
                "deterministic_fallback",
                toolsUsed,
                Map.of(
                        "order", details,
                        "dispatch", dispatch,
                        "tracking", riderLoc
                ),
                delay.code(),
                Instant.now()
        );
    }

    private SupportResponse callGeminiWithTools(String question,
                                                Order order,
                                                DelayClassifierService.DelayClassification delay,
                                                String apiKey) throws Exception {
        String url = String.format("%s/models/%s:generateContent?key=%s",
                props.gemini().baseUrl(), props.gemini().model(), apiKey);

        List<Map<String, Object>> toolDeclarations = List.of(
                Map.of("name", "get_order_details", "description", "Fetch current real order status, payment status, total, and timestamps."),
                Map.of("name", "get_order_status_history", "description", "Fetch chronological status transitions for the order."),
                Map.of("name", "get_dispatch_info", "description", "Fetch dispatch offer history, timeouts, and pending offers."),
                Map.of("name", "get_rider_location", "description", "Fetch assigned rider GPS location, online status, remaining distance, and ETA."),
                Map.of("name", "classify_delay_reason", "description", "Get the deterministic operational delay reason code and explanation.")
        );

        String systemPrompt = "You are Tomato Live customer support. Answer strictly using data returned by tool calls. "
                + "Never invent an order status, rider location, payment status, or ETA. "
                + "Clarify that any ETA is a straight-line Haversine estimate. Keep answers concise and helpful.";

        List<Map<String, Object>> contents = new ArrayList<>();
        contents.add(Map.of(
                "role", "user",
                "parts", List.of(Map.of("text", "Order ID: " + order.getId() + "\nCustomer question: " + question))
        ));

        List<String> toolsUsed = new ArrayList<>();
        Map<String, Object> collectedData = new java.util.LinkedHashMap<>();

        // Up to 2 tool-calling rounds
        for (int round = 0; round < 3; round++) {
            Map<String, Object> body = Map.of(
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                    "contents", contents,
                    "tools", List.of(Map.of("functionDeclarations", toolDeclarations))
            );
            String json = objectMapper.writeValueAsString(body);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(12))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("Gemini HTTP {}: {}", resp.statusCode(), resp.body());
                return null;
            }

            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
            if (!parts.isArray() || parts.isEmpty()) {
                return null;
            }

            List<Map<String, Object>> functionResponses = new ArrayList<>();
            List<Map<String, Object>> modelParts = new ArrayList<>();
            StringBuilder textOut = new StringBuilder();

            for (JsonNode part : parts) {
                if (part.has("functionCall")) {
                    String fnName = part.path("functionCall").path("name").asText();
                    toolsUsed.add(fnName);
                    Map<String, Object> result = toolService.executeTool(fnName, order);
                    collectedData.put(fnName, result);
                    modelParts.add(Map.of("functionCall", Map.of("name", fnName, "args", Map.of())));
                    functionResponses.add(Map.of("functionResponse", Map.of("name", fnName, "response", result)));
                } else if (part.has("text")) {
                    textOut.append(part.path("text").asText());
                }
            }

            if (functionResponses.isEmpty()) {
                String finalText = textOut.toString().trim();
                if (!finalText.isEmpty()) {
                    return new SupportResponse(finalText, "gemini_function_calling", toolsUsed,
                            collectedData, delay.code(), Instant.now());
                }
                return null;
            }

            contents.add(Map.of("role", "model", "parts", modelParts));
            contents.add(Map.of("role", "user", "parts", functionResponses));
        }

        return null;
    }

    private String shortId(String id) {
        return id != null && id.length() > 8 ? id.substring(0, 8) : id;
    }

    public record SupportResponse(
            String answer,
            String mode,
            @JsonProperty("tools_used") List<String> toolsUsed,
            @JsonProperty("tool_data") Map<String, Object> toolData,
            @JsonProperty("delay_reason") String delayReason,
            Instant timestamp
    ) {}
}
