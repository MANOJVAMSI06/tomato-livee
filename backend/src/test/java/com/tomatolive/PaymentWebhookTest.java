package com.tomatolive;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.eval.EvalService;
import com.tomatolive.payment.PaymentWebhookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentWebhookTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired EvalService evalService;

    private static final String SECRET = "whsec_aiopen_r2_test";

    @Test
    void enforcesSignatureTimestampReplayAndOrderAcceptGate() throws Exception {
        var actors = evalService.provisionActors(new EvalService.EvalActorsRequest(
                1, 1, 1, new EvalService.NearCoord(17.4483, 78.3915), 2));
        var cust = actors.customers().get(0);
        var rest = actors.restaurants().get(0);

        String orderBody = objectMapper.writeValueAsString(Map.of(
                "restaurant_id", rest.id(),
                "total", 299.00
        ));
        String orderJson = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + cust.token())
                        .header("Idempotency-Key", "pay-test-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(299.0))
                .andReturn().getResponse().getContentAsString();
        String orderId = objectMapper.readTree(orderJson).get("id").asText();

        // M6: restaurant CANNOT accept before payment succeeds
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + rest.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REQUIRED"));

        String eventId = "evt_" + UUID.randomUUID().toString().substring(0, 10);
        String webhookBody = "{\"id\":\"" + eventId + "\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"" + orderId + "\",\"amount\":299.00}}";
        long now = Instant.now().getEpochSecond();
        String validSig = "t=" + now + ",v1=" + PaymentWebhookService.computeHmacSha256Hex(SECRET, now + "." + webhookBody);

        // 1. Missing signature rejected
        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MISSING_WEBHOOK_SIGNATURE"));

        // 2. Forged signature rejected
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + now + ",v1=deadbeef0123456789")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_SIGNATURE"));

        // 3. Tampered payload rejected (amount altered after signing)
        String tampered = webhookBody.replace("299.00", "1.00");
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_SIGNATURE"));

        // 4. Stale timestamp rejected
        long staleTs = now - 600;
        String staleSig = "t=" + staleTs + ",v1=" + PaymentWebhookService.computeHmacSha256Hex(SECRET, staleTs + "." + webhookBody);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", staleSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("WEBHOOK_TIMESTAMP_EXPIRED"));

        // 5. Valid webhook succeeds
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment_status").value("SUCCEEDED"));

        // 6. Replayed event_id rejected
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WEBHOOK_REPLAY_DETECTED"));

        // 7. Now restaurant CAN accept!
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + rest.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }
}
