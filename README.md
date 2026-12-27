# Tomato Live

> **From kitchen to doorstep, in real time.**

Production-grade food delivery order dispatch, Redis GEO live GPS tracking, HMAC-verified payment webhooks, and grounded AI customer support backend — built for **AccioJob India AI Open Round 2 — Software Engineer (Backend)** with a companion React + TypeScript live web app.

---

## Feature & Evaluation Status

| Requirement | Status | Implementation |
| --- | --- | --- |
| **M1** Auth, 4 roles (JWT), validation, consistent error format, OpenAPI at `/docs` | Implemented | `auth/*`, `GlobalExceptionHandler`, `SecurityConfig`, `OpenApiConfig` |
| **M2** Order state machine + idempotent creation (`Idempotency-Key`) | Implemented | `OrderStateMachine`, `OrderService`, `idempotency_keys` DB unique index |
| **M3** Rider locations (Redis GEO + 60s offline detection) | Implemented | `RedisGeoLocationStore`, `RiderLocationService`, throttled DB snapshots |
| **M4** Async durable dispatch queue + 30s offer timeout + race safety | Implemented | `dispatch_jobs` outbox (`SKIP LOCKED`), `DispatchEngineService`, `DispatchWorker` |
| **M5** Live SSE tracking (`GET /api/orders/{id}/track`) + ETA | Implemented | `TrackingService`, `TrackingController`, heartbeat + disconnect cleanup |
| **M6** Signed payment webhook (`HMAC-SHA256`), replay protection, accept gate | Implemented | `PaymentWebhookService`, `PaymentWebhookController`, `payment_events` |
| **M7** Grounded AI support (`POST /api/support/ask`) + delay classifier | Implemented | `SupportService` (Gemini function calling + deterministic fallback), `DelayClassifierService` |
| **Test Hooks** `POST /api/eval/actors` & `GET /api/riders/{id}/offers` | Implemented | `EvalController` (`EVAL_ENABLED`), `RiderController` |
| **G1** Integration & concurrency race tests | Implemented | `TomatoLiveIntegrationAndConcurrencyTest`, `PaymentWebhookTest`, `PostgresContainerDispatchTest` |
| **G2** 200-order / 100-moving-rider simulator | Implemented | `scripts/simulator/simulate.py` |
| **Bonus** Route batching (2 orders), Surge-aware scoring, Rate limiting | Implemented | `SurgeScoringService`, `RateLimitFilter` |

---

## Tech Stack

- **Backend**: Java 21, Spring Boot 3.3.6, Spring Security 6 (JWT), Spring Data JPA, Hibernate, PostgreSQL 16, Redis 7 GEO, Flyway, Server-Sent Events (SSE), Springdoc OpenAPI (`/docs`), JUnit 5, Testcontainers
- **Frontend**: React 18, TypeScript, Vite, Tailwind CSS, TanStack Query, Leaflet + OpenStreetMap, Recharts, Framer Motion, Lucide Icons
- **Infra**: Docker, Docker Compose, GitHub Actions, Render Blueprint (`render.yaml`)

---

## Quick Start (Docker Compose)

```bash
cp .env.example .env
docker compose up --build
```

- **Frontend**: http://localhost:5173
- **Backend API**: http://localhost:8080
- **OpenAPI / Swagger UI**: http://localhost:8080/docs
- **Health Check**: http://localhost:8080/actuator/health

---

## Demo Accounts (seeded when `SEED_DEMO_DATA=true`)

Password for all demo accounts: `Tomato123!`

| Role | Email |
| --- | --- |
| Customer | `customer@tomatolive.app` |
| Restaurant | `restaurant@tomatolive.app` |
| Rider | `rider@tomatolive.app` |
| Admin Ops | `admin@tomatolive.app` |

---

## Required API Contract Examples

```bash
# 1. Provision evaluation actors (requires EVAL_ENABLED=true)
curl -X POST http://localhost:8080/api/eval/actors \
  -H "Content-Type: application/json" \
  -d '{"riders":2,"restaurants":1,"customers":1,"near":{"lat":17.4483,"lng":78.3915},"rider_capacity":2}'

# 2. Create idempotent order
curl -X POST http://localhost:8080/api/orders \
  -H "Authorization: Bearer <CUSTOMER_TOKEN>" \
  -H "Idempotency-Key: order-key-001" \
  -H "Content-Type: application/json" \
  -d '{"restaurant_id":"<REST_ID>","total":299.00}'

# 3. Signed payment webhook (WEBHOOK_SECRET=whsec_aiopen_r2_test)
# X-Signature: t=<unix_seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>
curl -X POST http://localhost:8080/api/payments/webhook \
  -H "Content-Type: application/json" \
  -H "X-Signature: t=<TS>,v1=<HEX_SIG>" \
  -d '{"id":"evt_123","type":"payment.succeeded","data":{"order_id":"<ORDER_ID>","amount":299.00}}'

# 4. Update order status (ACCEPTED -> READY enqueues durable dispatch job)
curl -X POST http://localhost:8080/api/orders/<ORDER_ID>/status \
  -H "Authorization: Bearer <RESTAURANT_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"status":"READY"}'

# 5. Rider GPS ping (every 5s; silent >60s -> offline)
curl -X POST http://localhost:8080/api/riders/<RIDER_ID>/location \
  -H "Authorization: Bearer <RIDER_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"lat":17.4483,"lng":78.3915}'

# 6. Poll rider offers
curl http://localhost:8080/api/riders/<RIDER_ID>/offers \
  -H "Authorization: Bearer <RIDER_TOKEN>"

# 7. Accept offer (atomic under Order -> Offer -> Rider row locks)
curl -X POST http://localhost:8080/api/riders/<RIDER_ID>/offers/<OFFER_ID>/accept \
  -H "Authorization: Bearer <RIDER_TOKEN>"

# 8. Live SSE tracking (Authorization header OR ?token=<jwt> for browser EventSource)
curl -N "http://localhost:8080/api/orders/<ORDER_ID>/track" \
  -H "Authorization: Bearer <CUSTOMER_TOKEN>"

# 9. Grounded AI Support
curl -X POST http://localhost:8080/api/support/ask \
  -H "Authorization: Bearer <CUSTOMER_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"order_id":"<ORDER_ID>","question":"Where is my order?"}'
```

---

## Testing & Simulation

```bash
# Backend unit, integration & concurrency race tests
cd backend && mvn test

# Frontend TypeScript & production build check
cd frontend && npm install && npm run build

# Automated evaluation contract check (zero-dependency Node 22 OR Python)
node scripts/evaluation/verify_contract.mjs --base-url http://localhost:8080
python scripts/evaluation/verify_contract.py --base-url http://localhost:8080

# 200-order / 100-moving-rider concurrency simulator
node scripts/simulator/simulate.mjs --base-url http://localhost:8080 --orders 200 --riders 100
python scripts/simulator/simulate.py --base-url http://localhost:8080 --orders 200 --riders 100
```

### Measured Local Simulation Benchmark (H2 PostgreSQL-mode + In-Memory GEO)

| Metric | Before fan-out fix | After fan-out fix |
| --- | --- | --- |
| Elapsed | 20.18s | **20.17s** |
| Orders created / webhooks OK / READY | 200 / 200 / 200 | **200 / 200 / 200** |
| Offers accepted in 20s | 54 | **189 (3.5×)** |
| Double assignments | 0 | **0** |
| Max rider load (capacity=2) | 2 | **2** |

*Fix applied*: accounted for `active_orders + pending_offers < capacity` in `DispatchEngineService`, expanded nearest-rider candidate window from `50` to `200`, and immediately released + re-queued offers on capacity race instead of waiting 30s.

---

## Environment Variables

See [`.env.example`](.env.example) for the complete list including `DATABASE_URL`, `REDIS_HOST`, `JWT_SECRET`, `EVAL_ENABLED`, `WEBHOOK_SECRET`, `PAYMENT_REQUIRED_FOR_ACCEPT`, `GEMINI_API_KEY`, and `CORS_ALLOWED_ORIGINS`.

---

## AI Usage Log

This project was developed with AI pair-programming assistance (Antigravity / Gemini) for architecture scaffolding, Spring Boot module authoring, test generation, React UI development, and documentation drafting. Every concurrency invariant (`Order → Offer → Rider` lock ordering, `FOR UPDATE SKIP LOCKED`, partial unique indexes, `TransactionTemplate` expiry commits, raw-body HMAC-SHA256 verification, and deterministic AI grounding) was reviewed and tested directly with Maven JUnit 5 tests and TypeScript compilation.

---

## Known Limitations

- Straight-line **Haversine ETA** (`HAVERSINE_STRAIGHT_LINE_ESTIMATE`) is used assuming a configurable average urban speed (`24 km/h`) rather than a live road-traffic routing API (OSRM/Google Maps).
- `RateLimitFilter` uses an in-memory fixed-window bucket per instance; multi-instance production deployments should share counters via Redis Lua scripts.
- Sustained 50,000 orders/day (~0.58 orders/s avg, ~5–10 orders/s peak) load testing on production Postgres/Redis hardware is left to deployment verification; only local unit/concurrency tests have been executed here.
- Deployment to Render/Vercel requires connecting a public GitHub repository and managed PostgreSQL + Redis instances.
