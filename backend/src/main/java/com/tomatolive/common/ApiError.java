package com.tomatolive.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        String code,
        String message,
        Instant timestamp,
        String path,
        String correlationId,
        Map<String, String> details
) {
    public static ApiError of(String code, String message, String path, String correlationId) {
        return new ApiError(code, message, Instant.now(), path, correlationId, null);
    }

    public static ApiError of(String code, String message, String path, String correlationId, Map<String, String> details) {
        return new ApiError(code, message, Instant.now(), path, correlationId, details);
    }
}
