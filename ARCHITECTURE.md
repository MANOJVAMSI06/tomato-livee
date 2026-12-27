# Tomato Live — Architecture

## 1. System Architecture

```mermaid
flowchart LR
    C[Customer / Web App] --> API[Spring Boot Modular Monolith]
    R[Restaurant Kitchen] --> API
    D[Rider App / GPS 5s] --> API
    P[Payment Provider] -->|HMAC-SHA256 Webhook| API
    E[Evaluator Harness] --> API

    API --> PG[(PostgreSQL 16\nOrders, Outbox Queue, Offers, Payments)]
    API --> RD[(Redis 7 GEO\nRider Coords & Last-Seen ZSET)]
    API --> SSE[SSE Tracking Gateway\n/api/orders/id/track]
    API --> AI[Support Module\nGemini Function Calling / Grounded Fallback]

    W[Async Dispatch Worker\nSKIP LOCKED] --> PG
    W --> RD
    W --> SSE
```

## 2. Database ER Overview

```mermaid
erDiagram
    USERS ||--o| RESTAURANTS : owns
    USERS ||--o| RIDERS : operates
    RESTAURANTS ||--o{ MENU_ITEMS : serves
    USERS ||--o{ ORDERS : places
    RESTAURANTS ||--o{ ORDERS : receives
    RIDERS ||--o{ ORDERS : delivers
    ORDERS ||--o{ ORDER_ITEMS : contains
    ORDERS ||--o{ ORDER_STATUS_HISTORY : audits
    ORDERS ||--o{ IDEMPOTENCY_KEYS : deduplicates
    ORDERS ||--o{ DISPATCH_JOBS : queues
    ORDERS ||--o{ DISPATCH_OFFERS : offers
    RIDERS ||--o{ DISPATCH_OFFERS : receives
    ORDERS ||--o{ PAYMENT_EVENTS : records
```

## 3. Order State Machine

```mermaid
stateDiagram-v2
    [*] --> PLACED : POST /api/orders (Idempotency-Key)
    PLACED --> ACCEPTED : Restaurant (requires payment SUCCEEDED)
    PLACED --> CANCELLED : Customer / Restaurant / Admin
    ACCEPTED --> READY : Restaurant (+ atomic dispatch_jobs insert)
    ACCEPTED --> CANCELLED : Customer / Restaurant / Admin
    READY --> PICKED_UP : Assigned Rider / Admin
    READY --> CANCELLED : Restaurant / Admin
    PICKED_UP --> DELIVERED : Assigned Rider / Admin
    DELIVERED --> [*]
    CANCELLED --> [*]
```

## 4. Async Dispatch & Concurrency Sequence

```mermaid
sequenceDiagram
    participant Rest as Restaurant
    participant API as OrderController
    participant DB as PostgreSQL
    participant W as DispatchWorker
    participant Redis as Redis GEO
    participant Rider as Rider

    Rest->>API: POST /api/orders/{id}/status {READY}
    API->>DB: TX: UPDATE orders SET status='READY' + INSERT dispatch_jobs
    API-->>Rest: 200 OK (no dispatch inside HTTP request!)

    W->>DB: SELECT ... FROM dispatch_jobs WHERE status IN ('PENDING','RETRY') FOR UPDATE SKIP LOCKED
    W->>Redis: GEOSEARCH riders within radius + check ZSET last_seen >= now-60s
    W->>DB: Filter active_orders < capacity, compute surge & batch score
    W->>DB: INSERT dispatch_offers (status=PENDING, expires_at=now+30s)

    Rider->>API: POST /api/riders/{id}/offers/{offerId}/accept
    API->>DB: TX: Lock Order -> Offer -> Rider (strict global order)
    API->>DB: Verify status=PENDING, now < expires_at, order unassigned, rider active_orders < capacity
    API->>DB: UPDATE rider.active_orders+1, offer=ACCEPTED, order.rider_id=id
    API-->>Rider: 200 OK (or 409 OFFER_EXPIRED with expiry committed)
```

## 5. Concurrency Control & Double-Assignment Prevention

Three independent defense-in-depth layers guarantee **zero double assignments** and **zero capacity violations**:

1. **Strict Global Lock Ordering (`Order → DispatchOffer → Rider`)**: Every mutating transaction locks `orders` first with `SELECT ... FOR UPDATE`, then `dispatch_offers`, then `riders`. This eliminates lock-inversion deadlocks.
2. **PostgreSQL Partial Unique Indexes & CHECK Constraints**:
   - `uq_pending_offer_per_order`: at most one `PENDING` offer per order.
   - `uq_accepted_offer_per_order`: at most one `ACCEPTED` offer per order.
   - `CHECK (active_orders >= 0 AND active_orders <= capacity)` on `riders`.
   - `uq_active_dispatch_job_per_order`: at most one active queue job per order.
3. **Explicit `TransactionTemplate` for Expiry Commits**: When a rider tries to accept an expired offer (`now >= expires_at`), the transaction persists `offer.status = EXPIRED` and re-enqueues a new `dispatch_jobs` row, **commits**, and only *then* throws `409 Conflict (OFFER_EXPIRED)`.

## 6. High-Frequency Location Scaling (Redis GEO)

- **Why not PostgreSQL per ping?** At 1,000 active riders pinging every 5s = 200 writes/s (17M writes/day). At 10,000 riders = 2,000 writes/s causing WAL amplification, HOT update churn, and index bloat in PostgreSQL.
- **Strategy**:
  - `GEOADD tomato:riders:geo lng lat riderId` (O(log N) geohash update in RAM).
  - `ZADD tomato:riders:last_seen epochMs riderId` (O(log N) heartbeat index).
  - `HSET tomato:rider:meta:{riderId}` (latest lat/lng/online/ts).
  - **60s Offline Detection**: Both query-time filtering (`last_seen >= now - 60s`) and a 15s background sweeper remove silent riders from the GEO index.
  - **Throttled Postgres Snapshots**: PostgreSQL `riders` row is only updated once per 60s or on online/offline transitions.

## 7. Payment Webhook Security

```mermaid
sequenceDiagram
    participant Provider as Payment Provider
    participant API as POST /api/payments/webhook
    participant DB as PostgreSQL

    Provider->>API: Raw JSON body + X-Signature: t=<ts>,v1=<hex>
    API->>API: Parse t & v1, reject if |now - ts| > 300s
    API->>API: Compute HMAC-SHA256(secret, "<ts>.<raw_body>")
    API->>API: Constant-time compare (MessageDigest.isEqual)
    API->>DB: Check UNIQUE event_id (reject replay with 409)
    API->>DB: Lock order FOR UPDATE, verify amount == order.total
    API->>DB: Insert payment_events + set order.payment_status = SUCCEEDED
    API-->>Provider: 200 OK
```

## 8. AI Support Grounding Flow

- User question hits `POST /api/support/ask` (authenticated, checked against prompt-injection guardrail regex).
- `SupportToolService.loadAuthorizedOrder` enforces ownership at the Java layer — never inside the LLM prompt.
- If `GEMINI_API_KEY` is set, Gemini calls real function declarations (`get_order_details`, `get_order_status_history`, `get_dispatch_info`, `get_rider_location`, `classify_delay_reason`).
- If `GEMINI_API_KEY` is absent/unreachable, the exact same authorized tools execute deterministically and return `mode: "deterministic_fallback"`.

## 9. Scalability Trade-Offs

- **Transactional Outbox vs Kafka/RabbitMQ**: A PostgreSQL `dispatch_jobs` table (`FOR UPDATE SKIP LOCKED`) avoids dual-write inconsistency and keeps deployment simple for 50k orders/day (~0.6–10 orders/s). Beyond ~500k orders/day, migrate job fan-out to Kafka/SQS while keeping the outbox publisher.
- **SSE vs WebSockets**: SSE is ideal here because live tracking is unidirectional (server → customer), traverses corporate HTTP/2 proxies effortlessly, and supports native `EventSource` reconnection.
- **Bonus Rate Limiting**: `RateLimitFilter` uses an in-memory fixed window for zero-latency single-node protection; swap to Redis INCR/Lua token buckets when horizontally scaling backend replicas.
