#!/usr/bin/env python3
"""
Tomato Live Simulator (G2):
Provisions 100 riders, 10 restaurants, 20 customers via POST /api/eval/actors,
keeps 100 riders moving with live GPS pings, creates 200 idempotent orders,
signs & sends HMAC-SHA256 payment webhooks, transitions orders to READY,
accepts offers concurrently, and asserts zero double assignments and zero
capacity violations.
"""
import argparse
import hashlib
import hmac
import json
import random
import threading
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed


def http_json(method: str, url: str, body=None, headers=None, timeout=15):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req_headers = {"Content-Type": "application/json"}
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            parsed = json.loads(raw)
        except Exception:
            parsed = {"raw": raw}
        return e.code, parsed


def sign_webhook(secret: str, raw_body: str, ts: int) -> str:
    msg = f"{ts}.{raw_body}".encode("utf-8")
    sig = hmac.new(secret.encode("utf-8"), msg, hashlib.sha256).hexdigest()
    return f"t={ts},v1={sig}"


def main():
    parser = argparse.ArgumentParser(description="Tomato Live 200-order / 100-rider simulator")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--orders", type=int, default=200)
    parser.add_argument("--riders", type=int, default=100)
    parser.add_argument("--restaurants", type=int, default=10)
    parser.add_argument("--customers", type=int, default=20)
    parser.add_argument("--capacity", type=int, default=2)
    parser.add_argument("--webhook-secret", default="whsec_aiopen_r2_test")
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    center = {"lat": 17.4483, "lng": 78.3915}

    print(f"[1/4] Provisioning {args.riders} riders, {args.restaurants} restaurants, {args.customers} customers...")
    st, actors = http_json("POST", f"{base}/api/eval/actors", {
        "riders": args.riders,
        "restaurants": args.restaurants,
        "customers": args.customers,
        "near": center,
        "rider_capacity": args.capacity,
    })
    assert st in (200, 201), f"Failed to provision actors: {st} {actors}"
    riders = actors["riders"]
    restaurants = actors["restaurants"]
    customers = actors["customers"]

    stop_event = threading.Event()
    rider_coords = {
        r["id"]: [
            center["lat"] + (random.random() - 0.5) * 0.02,
            center["lng"] + (random.random() - 0.5) * 0.02,
        ]
        for r in riders
    }

    accepted_by_order = {}
    accepted_by_rider = {r["id"]: 0 for r in riders}
    lock = threading.Lock()
    stats = {"orders_created": 0, "orders_ready": 0, "webhooks_ok": 0, "offers_accepted": 0, "double_assign": 0}

    def rider_loop(rider):
        rid = rider["id"]
        token = rider["token"]
        headers = {"Authorization": f"Bearer {token}"}
        while not stop_event.is_set():
            lat, lng = rider_coords[rid]
            lat += (random.random() - 0.5) * 0.0008
            lng += (random.random() - 0.5) * 0.0008
            rider_coords[rid] = [lat, lng]
            http_json("POST", f"{base}/api/riders/{rid}/location", {"lat": lat, "lng": lng}, headers, timeout=5)
            st_off, off_resp = http_json("GET", f"{base}/api/riders/{rid}/offers", headers=headers, timeout=5)
            if st_off == 200:
                for offer in off_resp.get("offers", []):
                    oid = offer["order_id"]
                    off_id = offer["offer_id"]
                    st_acc, _ = http_json("POST", f"{base}/api/riders/{rid}/offers/{off_id}/accept", {}, headers, timeout=5)
                    if st_acc == 200:
                        with lock:
                            stats["offers_accepted"] += 1
                            if oid in accepted_by_order:
                                stats["double_assign"] += 1
                            accepted_by_order[oid] = rid
                            accepted_by_rider[rid] += 1
            time.sleep(2.5)

    print(f"[2/4] Starting {len(riders)} moving rider threads...")
    rider_threads = [threading.Thread(target=rider_loop, args=(r,), daemon=True) for r in riders]
    for t in rider_threads:
        t.start()

    def create_and_ready_order(idx: int):
        cust = customers[idx % len(customers)]
        rest = restaurants[idx % len(restaurants)]
        total = round(199.0 + (idx % 6) * 50.0, 2)
        idem = f"sim-{uuid.uuid4().hex}"
        st_o, order = http_json(
            "POST",
            f"{base}/api/orders",
            {"restaurant_id": rest["id"], "total": total},
            {"Authorization": f"Bearer {cust['token']}", "Idempotency-Key": idem},
        )
        if st_o not in (200, 201):
            return False
        order_id = order["id"]
        with lock:
            stats["orders_created"] += 1

        wh_payload = json.dumps({
            "id": f"evt_sim_{uuid.uuid4().hex[:14]}",
            "type": "payment.succeeded",
            "data": {"order_id": order_id, "amount": total},
        })
        sig = sign_webhook(args.webhook_secret, wh_payload, int(time.time()))
        req = urllib.request.Request(
            f"{base}/api/payments/webhook",
            data=wh_payload.encode("utf-8"),
            headers={"Content-Type": "application/json", "X-Signature": sig},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                if resp.status == 200:
                    with lock:
                        stats["webhooks_ok"] += 1
        except Exception:
            return False

        rest_h = {"Authorization": f"Bearer {rest['token']}"}
        st_a, _ = http_json("POST", f"{base}/api/orders/{order_id}/status", {"status": "ACCEPTED"}, rest_h)
        st_r, _ = http_json("POST", f"{base}/api/orders/{order_id}/status", {"status": "READY"}, rest_h)
        if st_a == 200 and st_r == 200:
            with lock:
                stats["orders_ready"] += 1
            return True
        return False

    t0 = time.time()
    print(f"[3/4] Creating {args.orders} orders concurrently...")
    with ThreadPoolExecutor(max_workers=20) as pool:
        futs = [pool.submit(create_and_ready_order, i) for i in range(args.orders)]
        for f in as_completed(futs):
            f.result()

    print("[4/4] Waiting 15s for async dispatch worker to match remaining READY orders...")
    time.sleep(15)
    stop_event.set()

    elapsed = round(time.time() - t0, 2)
    max_load = max(accepted_by_rider.values()) if accepted_by_rider else 0
    print("\n=== SIMULATION REPORT ===")
    print(f"Elapsed:          {elapsed}s")
    print(f"Orders created:   {stats['orders_created']}")
    print(f"Webhooks ok:      {stats['webhooks_ok']}")
    print(f"Orders READY:     {stats['orders_ready']}")
    print(f"Offers accepted:  {stats['offers_accepted']}")
    print(f"Double assigns:   {stats['double_assign']}")
    print(f"Max rider load:   {max_load} (capacity={args.capacity})")
    assert stats["double_assign"] == 0, "INVARIANT VIOLATED: double assignment detected!"
    assert max_load <= args.capacity, "INVARIANT VIOLATED: rider capacity exceeded!"
    print("PASS: zero double assignments and zero capacity violations.")


if __name__ == "__main__":
    main()
