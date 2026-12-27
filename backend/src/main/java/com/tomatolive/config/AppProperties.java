package com.tomatolive.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Jwt jwt,
        Eval eval,
        Webhook webhook,
        Payment payment,
        Location location,
        Dispatch dispatch,
        RateLimit rateLimit,
        Gemini gemini,
        Cors cors,
        Seed seed
) {
    public record Jwt(String secret, long expirationSeconds) {}
    public record Eval(boolean enabled) {}
    public record Webhook(String secret, long maxSkewSeconds) {}
    public record Payment(boolean requiredForAccept) {}
    public record Location(String storeMode, long offlineThresholdSeconds, double defaultSpeedKmh,
                           long snapshotIntervalMs, long sweepIntervalMs) {}
    public record Dispatch(boolean enabled, double radiusKm, long offerTimeoutSeconds,
                           long pollIntervalMs, long expirySweepIntervalMs, int batchSize,
                           int maxRetries, long retryDelaySeconds, boolean batchingEnabled,
                           double batchingDetourKm, boolean surgeEnabled) {}
    public record RateLimit(boolean enabled, int requestsPerMinute, int locationRequestsPerMinute) {}
    public record Gemini(String apiKey, String model, String baseUrl) {}
    public record Cors(String allowedOrigins) {
        public List<String> originList() {
            if (allowedOrigins == null || allowedOrigins.isBlank()) {
                return List.of("http://localhost:5173");
            }
            return List.of(allowedOrigins.split(",")).stream()
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }
    }
    public record Seed(boolean enabled) {}
}
