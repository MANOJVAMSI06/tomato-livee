# Tomato Live — Technical Walkthrough & Interview Prep

## 1. How do you prevent double assignment under parallel dispatch and concurrent accepts?
We combine three independent layers:
- **Queue level**: `DispatchWorker` claims jobs using PostgreSQL `SELECT ... FOR UPDATE SKIP LOCKED` so two workers never process the same `dispatch_jobs` row concurrently.
- **Transaction level**: Both `processJob` and `acceptOffer` acquire pessimistic row locks in a strict global order (`Order → DispatchOffer → Rider`). When two threads race on the same order/offer, one waits on the `orders` row lock, sees `order.rider_id != null` (or `offer.status != PENDING`), and immediately fails with `409 Conflict`.
- **Database constraint level**: Partial unique indexes `uq_pending_offer_per_order` and `uq_accepted_offer_per_order` guarantee at the storage engine level that an order can never hold two pending or two accepted offers.

## 2. How is rider capacity strictly enforced?
Inside `acceptOfferTransactional`, we lock the `riders` row (`SELECT ... FOR UPDATE`), verify `rider.activeOrders < rider.capacity`, and increment `activeOrders` in the same transaction as setting `order.riderId`. PostgreSQL also enforces `CHECK (active_orders >= 0 AND active_orders <= capacity)`. When an order transitions to `DELIVERED` or `CANCELLED`, `activeOrders` is decremented under the same row lock.

## 3. What happens when a rider accepts after the 30-second timeout?
We **never** rely solely on the background expiry scheduler. Inside the transactional accept path we check `offer.isExpiredAt(Instant.now())` using server-side UTC time. If expired, we set `offer.status = EXPIRED`, mark `order.delayReason = OFFER_TIMEOUT`, enqueue a new `dispatch_jobs` row so the next nearest rider receives an offer immediately, **commit** that transaction via `TransactionTemplate`, and *then* throw `409 Conflict (OFFER_EXPIRED)`.

## 4. Why use `TransactionTemplate` instead of `@Transactional` on self-called methods?
Spring AOP `@Transactional` only intercepts calls passing through the external proxy bean. Calling `this.acceptOfferTransactional()` from inside `acceptOffer()` bypasses the proxy and silently runs without a transaction. Using `TransactionTemplate` explicitly guarantees transactional execution and cleanly lets us commit an expired-offer update before throwing a `409` `BusinessException`.

## 5. How do rider location writes scale for 50,000+ orders/day?
Every 5-second rider GPS ping writes strictly to **Redis** (`GEOADD`, `ZADD` heartbeat index, `HSET` metadata) in O(log N) memory time. PostgreSQL is **not** written on every ping; we throttle snapshots to once every 60 seconds per rider or on online/offline transitions. Silent riders (>60s without a ping) are excluded both at query time and by a 15-second background sweeper.

## 6. How does idempotent order creation prevent duplicates during retries or races?
Clients send `Idempotency-Key`. We compute a SHA-256 fingerprint of the canonical order payload and insert `(customer_id, idempotency_key, request_fingerprint, order_id)` inside the same transaction as `orders` with a DB `UNIQUE` constraint. Concurrent duplicates hit `DataIntegrityViolationException`, look up the winning row, return the existing order if fingerprints match (`X-Idempotent-Replay: true`), or reject with `409 IDEMPOTENCY_KEY_CONFLICT` if payloads differ.

## 7. How are payment webhook forgery and replay attacks prevented?
`POST /api/payments/webhook` reads the **exact raw request body string** (no JSON re-serialization), parses `t` and `v1` from `X-Signature`, rejects timestamps older/newer than 300s, computes `HMAC-SHA256(WEBHOOK_SECRET, "<t>.<rawBody>")`, compares with `MessageDigest.isEqual` (constant-time), checks a `UNIQUE` `event_id` in `payment_events` (rejecting replays with `409`), and verifies `amount == order.total`.

## 8. How do you guarantee AI support never invents order status or leaks another user's data?
Authorization happens in `SupportToolService.loadAuthorizedOrder` (Java layer), never in the LLM prompt. Every tool (`get_order_details`, `get_order_status_history`, `get_dispatch_info`, `get_rider_location`, `classify_delay_reason`) executes against real database/Redis state for that authorized order only. A regex guardrail blocks prompt-injection attempts, and when `GEMINI_API_KEY` is unset/unavailable, the system falls back deterministically using the exact same tool outputs.

## 9. How does the dispatch queue survive crashes and restarts?
`dispatch_jobs` is persisted inside PostgreSQL in the **same transaction** as setting `order.status = READY` (transactional outbox). If a worker dies mid-flight leaving a job in `PROCESSING`, `recoverStaleJobs()` resets jobs locked for more than 30s back to `RETRY`.

## 10. How would you scale this 10× further?
- Partition `orders`, `order_status_history`, and `payment_events` by month.
- Replace in-process `RateLimitFilter` with Redis Lua sliding-window counters across replicas.
- Move `TrackingService` SSE fan-out onto Redis Pub/Sub so any node can push updates to any open stream.
- Use a dedicated road-routing service (OSRM/Valhalla) instead of Haversine ETA estimates.
