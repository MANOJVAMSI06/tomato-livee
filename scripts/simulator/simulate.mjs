#!/usr/bin/env node
/**
 * Zero-dependency Node 22 simulator (G2): 200 orders & 100 moving riders.
 * Usage: node scripts/simulator/simulate.mjs --base-url http://localhost:8080 --orders 200 --riders 100
 */
import crypto from 'node:crypto';

const args = process.argv.slice(2);
const getArg = (name, def) => {
  const idx = args.indexOf(name);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : def;
};

const BASE = getArg('--base-url', 'http://localhost:8080').replace(/\/$/, '');
const ORDERS = Number(getArg('--orders', '200'));
const RIDERS = Number(getArg('--riders', '100'));
const RESTAURANTS = Number(getArg('--restaurants', '10'));
const CUSTOMERS = Number(getArg('--customers', '20'));
const CAPACITY = Number(getArg('--capacity', '2'));
const SECRET = getArg('--webhook-secret', 'whsec_aiopen_r2_test');

async function req(method, path, { body, rawBody, headers = {} } = {}) {
  try {
    const res = await fetch(`${BASE}${path}`, {
      method,
      headers: { 'Content-Type': 'application/json', ...headers },
      body: rawBody !== undefined ? rawBody : body !== undefined ? JSON.stringify(body) : undefined,
    });
    const text = await res.text();
    let json = null;
    try { json = JSON.parse(text); } catch { /* ignore */ }
    return { status: res.status, json };
  } catch {
    return { status: 0, json: null };
  }
}

function sign(secret, raw, ts) {
  const mac = crypto.createHmac('sha256', secret).update(`${ts}.${raw}`).digest('hex');
  return `t=${ts},v1=${mac}`;
}

async function main() {
  const center = { lat: 17.4483, lng: 78.3915 };
  console.log(`[1/4] Provisioning ${RIDERS} riders, ${RESTAURANTS} restaurants, ${CUSTOMERS} customers...`);
  const act = await req('POST', '/api/eval/actors', {
    body: { riders: RIDERS, restaurants: RESTAURANTS, customers: CUSTOMERS, near: center, rider_capacity: CAPACITY },
  });
  if (act.status !== 200 && act.status !== 201) {
    throw new Error(`Actor provisioning failed: ${act.status}`);
  }
  const { riders, restaurants, customers } = act.json;

  const coords = new Map(riders.map((r) => [
    r.id,
    [center.lat + (Math.random() - 0.5) * 0.02, center.lng + (Math.random() - 0.5) * 0.02],
  ]));
  const acceptedByOrder = new Map();
  const acceptedByRider = new Map(riders.map((r) => [r.id, 0]));
  const stats = { ordersCreated: 0, webhooksOk: 0, ordersReady: 0, offersAccepted: 0, doubleAssign: 0 };

  let running = true;
  const riderLoop = async (rider) => {
    const auth = { Authorization: `Bearer ${rider.token}` };
    while (running) {
      const [lat, lng] = coords.get(rider.id);
      const nLat = lat + (Math.random() - 0.5) * 0.0008;
      const nLng = lng + (Math.random() - 0.5) * 0.0008;
      coords.set(rider.id, [nLat, nLng]);
      await req('POST', `/api/riders/${rider.id}/location`, { body: { lat: nLat, lng: nLng }, headers: auth });
      const off = await req('GET', `/api/riders/${rider.id}/offers`, { headers: auth });
      if (off.status === 200 && Array.isArray(off.json?.offers)) {
        for (const o of off.json.offers) {
          const acc = await req('POST', `/api/riders/${rider.id}/offers/${o.offer_id}/accept`, { body: {}, headers: auth });
          if (acc.status === 200) {
            stats.offersAccepted++;
            if (acceptedByOrder.has(o.order_id)) stats.doubleAssign++;
            acceptedByOrder.set(o.order_id, rider.id);
            acceptedByRider.set(rider.id, (acceptedByRider.get(rider.id) || 0) + 1);
          }
        }
      }
      await new Promise((r) => setTimeout(r, 2000));
    }
  };

  console.log(`[2/4] Starting ${riders.length} moving rider loops...`);
  const loops = riders.map(riderLoop);

  const createOrder = async (i) => {
    const cust = customers[i % customers.length];
    const rest = restaurants[i % restaurants.length];
    const total = Number((199 + (i % 6) * 50).toFixed(2));
    const o = await req('POST', '/api/orders', {
      body: { restaurant_id: rest.id, total },
      headers: { Authorization: `Bearer ${cust.token}`, 'Idempotency-Key': `sim-${crypto.randomUUID()}` },
    });
    if (o.status !== 200 && o.status !== 201) return;
    stats.ordersCreated++;
    const oid = o.json.id;
    const raw = JSON.stringify({
      id: `evt_sim_${crypto.randomBytes(6).toString('hex')}`,
      type: 'payment.succeeded',
      data: { order_id: oid, amount: total },
    });
    const wh = await req('POST', '/api/payments/webhook', {
      rawBody: raw,
      headers: { 'X-Signature': sign(SECRET, raw, Math.floor(Date.now() / 1000)) },
    });
    if (wh.status !== 200) return;
    stats.webhooksOk++;
    const rh = { Authorization: `Bearer ${rest.token}` };
    const a = await req('POST', `/api/orders/${oid}/status`, { body: { status: 'ACCEPTED' }, headers: rh });
    const rd = await req('POST', `/api/orders/${oid}/status`, { body: { status: 'READY' }, headers: rh });
    if (a.status === 200 && rd.status === 200) stats.ordersReady++;
  };

  const t0 = Date.now();
  console.log(`[3/4] Firing ${ORDERS} orders in parallel batches of 20...`);
  for (let i = 0; i < ORDERS; i += 20) {
    const batch = [];
    for (let j = i; j < Math.min(i + 20, ORDERS); j++) batch.push(createOrder(j));
    await Promise.all(batch);
  }

  console.log('[4/4] Letting async dispatch worker settle for 15s...');
  await new Promise((r) => setTimeout(r, 15000));
  running = false;
  await Promise.allSettled(loops);

  const maxLoad = Math.max(0, ...acceptedByRider.values());
  console.log('\n=== SIMULATION REPORT ===');
  console.log(`Elapsed:          ${((Date.now() - t0) / 1000).toFixed(2)}s`);
  console.log(`Orders created:   ${stats.ordersCreated}`);
  console.log(`Webhooks ok:      ${stats.webhooksOk}`);
  console.log(`Orders READY:     ${stats.ordersReady}`);
  console.log(`Offers accepted:  ${stats.offersAccepted}`);
  console.log(`Double assigns:   ${stats.doubleAssign}`);
  console.log(`Max rider load:   ${maxLoad} (capacity=${CAPACITY})`);
  if (stats.doubleAssign !== 0) throw new Error('Double assignment detected!');
  if (maxLoad > CAPACITY) throw new Error('Rider capacity exceeded!');
  console.log('PASS: zero double assignments and zero capacity violations.');
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
