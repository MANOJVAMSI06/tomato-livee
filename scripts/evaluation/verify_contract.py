#!/usr/bin/env python3
"""
Automated evaluation contract verifier for Tomato Live.
Run against local Docker Compose OR live deployed HTTPS URL.
"""
import argparse
import hashlib
import hmac
import json
import time
import urllib.error
import urllib.request
import uuid


def req(method, url, body=None, headers=None, raw_body=None):
    data = raw_body.encode("utf-8") if raw_body is not None else (json.dumps(body).encode("utf-8") if body is not None else None)
    h = {"Content-Type": "application/json"}
    if headers:
        h.update(headers)
    r = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(r, timeout=15) as resp:
            txt = resp.read().decode("utf-8")
            try:
                return resp.status, json.loads(txt)
            except Exception:
                return resp.status, txt
    except urllib.error.HTTPError as e:
        txt = e.read().decode("utf-8")
        try:
            return e.code, json.loads(txt)
        except Exception:
            return e.code, txt


def sign(secret, raw, ts):
    mac = hmac.new(secret.encode(), f"{ts}.{raw}".encode(), hashlib.sha256).hexdigest()
    return f"t={ts},v1={mac}"


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--base-url", default="http://localhost:8080")
    p.add_argument("--webhook-secret", default="whsec_aiopen_r2_test")
    args = p.parse_args()
    b = args.base_url.rstrip("/")

    # 1. Health & /docs
    st, _ = req("GET", f"{b}/actuator/health")
    assert st == 200, f"Health failed: {st}"
    st, _ = req("GET", f"{b}/docs")
    assert st in (200, 302), f"/docs failed: {st}"
    print("[OK] Health & OpenAPI /docs")

    # 2. Eval actors contract
    st, actors = req("POST", f"{b}/api/eval/actors", {
        "riders": 2, "restaurants": 1, "customers": 2,
        "near": {"lat": 17.4483, "lng": 78.3915}, "rider_capacity": 2,
    })
    assert st in (200, 201), f"eval actors failed: {st} {actors}"
    r1, r2 = actors["riders"][0], actors["riders"][1]
    rest = actors["restaurants"][0]
    c1, c2 = actors["customers"][0], actors["customers"][1]
    print("[OK] POST /api/eval/actors")

    # 3. Idempotent order creation
    idem = f"verify-{uuid.uuid4().hex}"
    st1, o1 = req("POST", f"{b}/api/orders", {"restaurant_id": rest["id"], "total": 299.00},
                  {"Authorization": f"Bearer {c1['token']}", "Idempotency-Key": idem})
    st2, o2 = req("POST", f"{b}/api/orders", {"restaurant_id": rest["id"], "total": 299.00},
                  {"Authorization": f"Bearer {c1['token']}", "Idempotency-Key": idem})
    assert st1 in (200, 201) and st2 in (200, 201) and o1["id"] == o2["id"], "Idempotency failed"
    assert {"id", "status", "total"}.issubset(o1.keys()), "Missing required order JSON fields"
    oid = o1["id"]
    print("[OK] POST /api/orders (Idempotency-Key)")

    # 4. BOLA check
    st, _ = req("GET", f"{b}/api/orders/{oid}", headers={"Authorization": f"Bearer {c2['token']}"})
    assert st == 403, f"Expected 403 BOLA rejection, got {st}"
    print("[OK] Ownership / BOLA protection")

    # 5. Payment gate before accept + forged/replay webhook rejection
    st, _ = req("POST", f"{b}/api/orders/{oid}/status", {"status": "ACCEPTED"},
                {"Authorization": f"Bearer {rest['token']}"})
    assert st == 409, f"Expected 409 PAYMENT_REQUIRED, got {st}"

    raw = json.dumps({"id": f"evt_{uuid.uuid4().hex[:12]}", "type": "payment.succeeded",
                      "data": {"order_id": oid, "amount": 299.00}})
    now = int(time.time())
    st, _ = req("POST", f"{b}/api/payments/webhook", raw_body=raw,
                headers={"X-Signature": f"t={now},v1=deadbeef"})
    assert st == 401, f"Expected 401 forged signature, got {st}"

    valid_sig = sign(args.webhook_secret, raw, now)
    st, _ = req("POST", f"{b}/api/payments/webhook", raw_body=raw, headers={"X-Signature": valid_sig})
    assert st == 200, f"Valid webhook failed: {st}"
    st, _ = req("POST", f"{b}/api/payments/webhook", raw_body=raw, headers={"X-Signature": valid_sig})
    assert st == 409, f"Expected 409 replay rejection, got {st}"
    print("[OK] POST /api/payments/webhook (HMAC, tamper, replay)")

    # 6. Illegal skip rejected, legal ACCEPTED -> READY succeeds
    st, _ = req("POST", f"{b}/api/orders/{oid}/status", {"status": "DELIVERED"},
                {"Authorization": f"Bearer {rest['token']}"})
    assert st == 409, f"Illegal transition not rejected: {st}"
    st, _ = req("POST", f"{b}/api/orders/{oid}/status", {"status": "ACCEPTED"},
                {"Authorization": f"Bearer {rest['token']}"})
    assert st == 200
    st, _ = req("POST", f"{b}/api/orders/{oid}/status", {"status": "READY"},
                {"Authorization": f"Bearer {rest['token']}"})
    assert st == 200
    print("[OK] Order state machine transitions")

    # 7. Rider location ping & offer polling
    st, _ = req("POST", f"{b}/api/riders/{r1['id']}/location", {"lat": 17.4483, "lng": 78.3915},
                {"Authorization": f"Bearer {r1['token']}"})
    assert st == 200
    time.sleep(2.5)
    st, off = req("GET", f"{b}/api/riders/{r1['id']}/offers", headers={"Authorization": f"Bearer {r1['token']}"})
    assert st == 200 and "offers" in off
    if not off["offers"]:
        st, off = req("GET", f"{b}/api/riders/{r2['id']}/offers", headers={"Authorization": f"Bearer {r2['token']}"})
        assert st == 200 and "offers" in off
    print("[OK] POST /api/riders/{id}/location & GET /api/riders/{id}/offers")

    # 8. AI support grounded answer
    st, sup = req("POST", f"{b}/api/support/ask", {"order_id": oid, "question": "Where is my order?"},
                  {"Authorization": f"Bearer {c1['token']}"})
    assert st == 200 and "answer" in sup and "tools_used" in sup
    print("[OK] POST /api/support/ask")

    print("\nALL CONTRACT CHECKS PASSED.")


if __name__ == "__main__":
    main()
