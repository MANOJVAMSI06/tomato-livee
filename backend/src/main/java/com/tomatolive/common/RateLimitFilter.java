package com.tomatolive.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bonus: Fixed-window API rate limiter per client IP and route bucket.
 * Protects ingestion and order APIs from abusive bursts while keeping high
 * ceilings for legitimate 5-second rider GPS pings and evaluation bursts.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final Map<String, WindowBucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(AppProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!props.rateLimit().enabled()) {
            return true;
        }
        String path = request.getRequestURI();
        return path.startsWith("/actuator")
                || path.startsWith("/docs")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/v3/api-docs")
                || path.endsWith("/track");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean isLocationPing = path.endsWith("/location");
        int limit = isLocationPing
                ? props.rateLimit().locationRequestsPerMinute()
                : props.rateLimit().requestsPerMinute();
        String clientIp = extractClientIp(request);
        String key = (isLocationPing ? "loc:" : "api:") + clientIp;

        long nowMinute = System.currentTimeMillis() / 60_000L;
        WindowBucket bucket = buckets.computeIfAbsent(key, k -> new WindowBucket(nowMinute));
        int current = bucket.increment(nowMinute);
        int remaining = Math.max(0, limit - current);

        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

        if (current > limit) {
            long retryAfter = 60 - ((System.currentTimeMillis() / 1000L) % 60L);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            ApiError error = ApiError.of(
                    "RATE_LIMIT_EXCEEDED",
                    "Too many requests. Please retry after " + retryAfter + " seconds.",
                    path,
                    MDC.get(CorrelationIdFilter.MDC_KEY)
            );
            objectMapper.writeValue(response.getOutputStream(), error);
            return;
        }

        // Light periodic cleanup if map grows large
        if (buckets.size() > 10_000) {
            buckets.entrySet().removeIf(e -> e.getValue().minute.get() < nowMinute - 1);
        }

        filterChain.doFilter(request, response);
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    private static final class WindowBucket {
        final AtomicLong minute;
        final AtomicInteger count = new AtomicInteger(0);

        WindowBucket(long minute) {
            this.minute = new AtomicLong(minute);
        }

        int increment(long nowMinute) {
            long prev = minute.get();
            if (prev != nowMinute && minute.compareAndSet(prev, nowMinute)) {
                count.set(1);
                return 1;
            }
            return count.incrementAndGet();
        }
    }
}
