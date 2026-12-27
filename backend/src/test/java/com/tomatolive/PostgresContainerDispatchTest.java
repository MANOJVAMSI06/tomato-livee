package com.tomatolive;

import com.tomatolive.dispatch.DispatchEngineService;
import com.tomatolive.eval.EvalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Real PostgreSQL + Flyway migration integration test.
 * Executes automatically in CI or any machine with Docker running.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class PostgresContainerDispatchTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("tomatolive_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry reg) {
        reg.add("spring.datasource.url", postgres::getJdbcUrl);
        reg.add("spring.datasource.username", postgres::getUsername);
        reg.add("spring.datasource.password", postgres::getPassword);
        reg.add("spring.flyway.enabled", () -> "true");
        reg.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        reg.add("app.location.store-mode", () -> "memory");
        reg.add("app.dispatch.enabled", () -> "false");
        reg.add("app.seed.enabled", () -> "false");
    }

    @Autowired EvalService evalService;
    @Autowired DispatchEngineService dispatchEngine;

    @Test
    void flywaySchemaAndSkipLockedQueueWorkOnPostgres16() {
        var actors = evalService.provisionActors(new EvalService.EvalActorsRequest(
                2, 1, 1, new EvalService.NearCoord(17.4483, 78.3915), 2));
        assertEquals(2, actors.riders().size());
        assertEquals(0, dispatchEngine.claimJobIds("pg-worker", 10).size());
    }
}
