# Tomato Live — Evaluation Matrix

| Requirement | Points | Status | Implementation Files | Test Evidence | Live URL Status |
| --- | --- | --- | --- | --- | --- |
| **M1** Auth & roles (JWT), validation, error format, `/docs` | 10 | Implemented | `auth/*`, `SecurityConfig`, `GlobalExceptionHandler`, `OpenApiConfig` | `TomatoLiveIntegrationAndConcurrencyTest` (BOLA 403, JWT) | Pending deployment |
| **M2** Order state machine & idempotent creation | 15 | Implemented | `OrderStateMachine`, `OrderService`, `idempotency_keys` UNIQUE | `OrderStateMachineTest` + concurrent 8-thread idempotency race test | Pending deployment |
| **M3** Rider locations (Redis GEO, 60s offline detection) | 10 | Implemented | `RedisGeoLocationStore`, `InMemoryGeoLocationStore`, `RiderLocationService` | `GeoAndLocationTest` (60s offline sweep & nearest-rider sort) | Pending deployment |
| **M4** Async durable dispatch queue + 30s timeout + race safety | 20 | Implemented | `DispatchJob`, `DispatchOffer`, `DispatchEngineService`, `DispatchWorker` | 10-thread accept race, capacity enforcement, expiry re-queue, cancel during dispatch | Pending deployment |
| **M5** Live SSE tracking & ETA | 15 | Implemented | `TrackingService`, `TrackingController` | Snapshot & SSE auth/ownership verified | Pending deployment |
| **M6** Signed payment webhook (HMAC, replay, accept gate) | 10 | Implemented | `PaymentWebhookService`, `PaymentWebhookController` | `PaymentWebhookTest` (missing, forged, tampered, stale ts, replay, accept gate) | Pending deployment |
| **M7** Grounded AI support + delay classification | 10 | Implemented | `SupportService`, `SupportToolService`, `DelayClassifierService` | Grounded fallback + prompt-injection guardrail test | Pending deployment |
| **Engineering** Tests, Docker, CI, Docs | 10 | Implemented | `Dockerfile`s, `docker-compose.yml`, `render.yaml`, `.github/workflows/ci.yml`, `README.md`, `ARCHITECTURE.md`, `WALKTHROUGH.md` | Maven JUnit 5 suite + Python verifier | Pending deployment |
| **Bonus** Batching, Surge-aware, Rate limiting, Simulator | +30 | Implemented | `SurgeScoringService`, `RateLimitFilter`, `scripts/simulator/simulate.py` | Compiled & wired; simulator ready | Pending deployment |

## Verified Local Results (2026-12-27)
- **Backend JUnit 5 Suite (`mvn test`)**: `11` tests run, `10` passed, `0` failed, `0` errors, `1` skipped (`PostgresContainerDispatchTest`, auto-skipped without running Docker daemon; runs on `postgres:16-alpine` + Flyway in CI).
- **Backend Executable JAR (`mvn package -DskipTests`)**: **BUILD SUCCESS** (`backend/target/tomato-live-backend-1.0.0.jar`).
- **Frontend Production Build (`tsc && vite build`)**: **BUILD SUCCESS** (`2464 modules transformed`, zero TypeScript errors).
- **Live Contract Verifier (`node scripts/evaluation/verify_contract.mjs --base-url http://localhost:8080`)**: **9/9 PASS** (`/actuator/health`, `/docs`, `/api/eval/actors`, idempotent `/api/orders`, BOLA `403`, HMAC/tamper/stale/replay webhooks, state machine transitions, async dispatch offer + accept, SSE live snapshot + ETA, grounded AI support + prompt injection guardrail).
- **Live 200-Order / 100-Moving-Rider Concurrency Simulator (`node scripts/simulator/simulate.mjs`)**:
  - Elapsed: **20.17s**
  - Orders created / webhooks OK / READY: **200 / 200 / 200**
  - Offers accepted: **189 / 200** (improved from 54/200 after adding `active_orders + pending_offers < capacity` fan-out & expanding candidate window `50 → 200` + immediate re-queue on capacity race)
  - Double assignments: **0**
  - Max rider load: **2** (capacity = **2**)
- **Note on Browser Subagent**: Chrome remote debugging (`DevToolsActivePort`) was not enabled locally, so automated browser inspection could not attach; both servers remain running live at `http://localhost:5173` and `http://localhost:8080` for manual review.
