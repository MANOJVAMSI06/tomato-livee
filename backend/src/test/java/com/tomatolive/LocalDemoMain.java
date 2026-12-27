package com.tomatolive;

import org.springframework.boot.SpringApplication;

/**
 * Convenience launcher for running the full Tomato Live backend locally without Docker.
 * Uses test-scoped H2 (PostgreSQL mode) + in-memory GEO index + real Spring Security,
 * async DispatchWorker, SSE TrackingService, HMAC webhook verifier, and demo seed data.
 * Production JAR always uses PostgreSQL 16 + Flyway + Redis 7 GEO.
 */
public class LocalDemoMain {
    public static void main(String[] args) {
        System.setProperty("spring.profiles.active", "local");
        SpringApplication.run(TomatoLiveApplication.class, args);
    }
}
