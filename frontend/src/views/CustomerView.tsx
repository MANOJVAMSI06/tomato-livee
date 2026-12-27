import { useEffect, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  Search, Star, Clock, ShoppingBag, Plus, Minus, ArrowLeft,
  CreditCard, MapPin, MessageSquare, Send, ShieldCheck, XCircle, Sparkles,
} from 'lucide-react';
import { Api, API_BASE_URL, extractErrorMessage } from '../api';
import type { AuthSession, MenuItem, Order, Restaurant, SupportResponse, TrackingEvent } from '../types';
import { LiveMap, type MapPin as MapPinData } from '../components/LiveMap';
import { StatusBadge } from '../components/StatusBadge';

interface CustomerViewProps {
  session: AuthSession | null;
  onRequireAuth: () => void;
  notify: (msg: string, tone?: 'ok' | 'err') => void;
}

export function CustomerView({ session, onRequireAuth, notify }: CustomerViewProps) {
  const qc = useQueryClient();
  const [search, setSearch] = useState('');
  const [selectedRestId, setSelectedRestId] = useState<string | null>(null);
  const [cart, setCart] = useState<Array<{ item: MenuItem; qty: number }>>([]);
  const [cartRest, setCartRest] = useState<Restaurant | null>(null);
  const [address, setAddress] = useState('Tower B, Cyber Gateway, HITEC City, Hyderabad');
  const [activeOrderId, setActiveOrderId] = useState<string | null>(null);
  const [tracking, setTracking] = useState<TrackingEvent | null>(null);
  const [chatQuestion, setChatQuestion] = useState('');
  const [chatHistory, setChatHistory] = useState<Array<{ q: string; resp: SupportResponse }>>([]);
  const [busy, setBusy] = useState(false);

  const restaurantsQuery = useQuery({
    queryKey: ['restaurants', search],
    queryFn: () => Api.listRestaurants(search),
  });

  const detailQuery = useQuery({
    queryKey: ['restaurant', selectedRestId],
    queryFn: () => Api.getRestaurant(selectedRestId!),
    enabled: !!selectedRestId,
  });

  const ordersQuery = useQuery({
    queryKey: ['orders', session?.user_id],
    queryFn: () => Api.listOrders(),
    enabled: !!session && (session.role === 'CUSTOMER' || session.role === 'ADMIN'),
    refetchInterval: 5000,
  });

  // Live SSE subscription for active order
  useEffect(() => {
    if (!activeOrderId || !session?.token) {
      setTracking(null);
      return;
    }
    const base = API_BASE_URL || '';
    const url = `${base}/api/orders/${activeOrderId}/track?token=${encodeURIComponent(session.token)}`;
    const es = new EventSource(url);
    es.addEventListener('tracking', (ev) => {
      try {
        const data = JSON.parse((ev as MessageEvent).data) as TrackingEvent;
        setTracking(data);
        qc.invalidateQueries({ queryKey: ['orders'] });
      } catch {
        // ignore parse error
      }
    });
    es.onerror = () => {
      // EventSource reconnects automatically
    };
    return () => es.close();
  }, [activeOrderId, session?.token, qc]);

  const activeOrder: Order | undefined = useMemo(
    () => ordersQuery.data?.find((o) => o.id === activeOrderId) || ordersQuery.data?.[0],
    [ordersQuery.data, activeOrderId]
  );

  useEffect(() => {
    if (!activeOrderId && ordersQuery.data && ordersQuery.data.length > 0) {
      setActiveOrderId(ordersQuery.data[0].id);
    }
  }, [ordersQuery.data, activeOrderId]);

  const cartTotal = cart.reduce((sum, entry) => sum + Number(entry.item.price) * entry.qty, 0);

  function addToCart(rest: Restaurant, item: MenuItem) {
    if (cartRest && cartRest.id !== rest.id) {
      setCart([{ item, qty: 1 }]);
      setCartRest(rest);
      notify(`Started a new cart from ${rest.name}.`);
      return;
    }
    setCartRest(rest);
    setCart((prev) => {
      const idx = prev.findIndex((p) => p.item.id === item.id);
      if (idx >= 0) {
        return prev.map((p, i) => (i === idx ? { ...p, qty: p.qty + 1 } : p));
      }
      return [...prev, { item, qty: 1 }];
    });
  }

  function updateQty(itemId: string, delta: number) {
    setCart((prev) =>
      prev
        .map((p) => (p.item.id === itemId ? { ...p, qty: p.qty + delta } : p))
        .filter((p) => p.qty > 0)
    );
  }

  async function placeOrder(payImmediately: boolean) {
    if (!session) {
      onRequireAuth();
      return;
    }
    if (!cartRest || cart.length === 0) return;
    setBusy(true);
    try {
      const idemKey = `ui-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
      const order = await Api.createOrder(
        {
          restaurant_id: cartRest.id,
          items: cart.map((c) => ({ menu_item_id: c.item.id, quantity: c.qty })),
          delivery_address: address,
          delivery_lat: cartRest.lat + 0.0085,
          delivery_lng: cartRest.lng + 0.0072,
        },
        idemKey
      );
      if (payImmediately) {
        await Api.simulatePayment(order.id);
        notify('Order placed & signed payment webhook verified!');
      } else {
        notify('Order placed! Complete payment so the restaurant can accept.');
      }
      setCart([]);
      setCartRest(null);
      setSelectedRestId(null);
      setActiveOrderId(order.id);
      await qc.invalidateQueries({ queryKey: ['orders'] });
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    } finally {
      setBusy(false);
    }
  }

  async function payOrder(orderId: string) {
    setBusy(true);
    try {
      await Api.simulatePayment(orderId);
      notify('Payment webhook (HMAC-SHA256) verified & succeeded!');
      await qc.invalidateQueries({ queryKey: ['orders'] });
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    } finally {
      setBusy(false);
    }
  }

  async function cancelOrder(orderId: string) {
    setBusy(true);
    try {
      await Api.updateOrderStatus(orderId, 'CANCELLED', 'Cancelled by customer');
      notify('Order cancelled.');
      await qc.invalidateQueries({ queryKey: ['orders'] });
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    } finally {
      setBusy(false);
    }
  }

  async function sendSupport(e: React.FormEvent, preset?: string) {
    e.preventDefault();
    if (!session) {
      onRequireAuth();
      return;
    }
    const q = (preset ?? chatQuestion).trim();
    if (!q) return;
    setBusy(true);
    try {
      const resp = await Api.askSupport(q, activeOrder?.id);
      setChatHistory((prev) => [...prev, { q, resp }]);
      setChatQuestion('');
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    } finally {
      setBusy(false);
    }
  }

  const mapPins: MapPinData[] = [];
  const routePts: Array<[number, number]> = [];
  if (tracking) {
    mapPins.push({ id: 'rest', lat: tracking.restaurant_lat, lng: tracking.restaurant_lng, label: 'Restaurant', kind: 'restaurant' });
    mapPins.push({ id: 'cust', lat: tracking.delivery_lat, lng: tracking.delivery_lng, label: 'Your doorstep', kind: 'customer' });
    routePts.push([tracking.restaurant_lat, tracking.restaurant_lng]);
    if (tracking.rider_lat != null && tracking.rider_lng != null) {
      mapPins.push({
        id: 'rider',
        lat: tracking.rider_lat,
        lng: tracking.rider_lng,
        label: `Rider (${tracking.rider_online ? 'Online' : 'Offline'})`,
        kind: 'rider',
      });
      routePts.push([tracking.rider_lat, tracking.rider_lng]);
    }
    routePts.push([tracking.delivery_lat, tracking.delivery_lng]);
  } else if (activeOrder) {
    mapPins.push({ id: 'rest', lat: activeOrder.restaurant_lat, lng: activeOrder.restaurant_lng, label: activeOrder.restaurant_name, kind: 'restaurant' });
    mapPins.push({ id: 'cust', lat: activeOrder.delivery_lat, lng: activeOrder.delivery_lng, label: 'Your doorstep', kind: 'customer' });
    routePts.push([activeOrder.restaurant_lat, activeOrder.restaurant_lng], [activeOrder.delivery_lat, activeOrder.delivery_lng]);
  }

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
      {/* Left main column: discovery or menu */}
      <div className="lg:col-span-8 space-y-6">
        {!selectedRestId ? (
          <>
            <div className="rounded-3xl bg-white border border-warm-border p-6 shadow-soft flex flex-col md:flex-row md:items-center justify-between gap-4">
              <div>
                <p className="text-xs font-bold uppercase tracking-wider text-tomato-500 mb-1">HITEC City · Live Dispatch</p>
                <h1 className="text-2xl md:text-3xl font-extrabold tracking-tight text-warm-ink">
                  Cravings, delivered in real time.
                </h1>
                <p className="text-sm text-warm-muted mt-1">
                  Order with idempotent checkout, HMAC-verified payments, Redis GEO rider matching, and live SSE ETA.
                </p>
              </div>
              <div className="relative w-full md:w-72">
                <Search className="w-4 h-4 text-warm-muted absolute left-3.5 top-3" />
                <input
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                  placeholder="Search biryani, pizza, ramen..."
                  className="w-full pl-10 pr-4 py-2.5 rounded-2xl border border-warm-border bg-warm-bg text-sm focus:outline-none focus:ring-2 focus:ring-tomato-500/30"
                />
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              {(restaurantsQuery.data || []).map((rest, idx) => (
                <motion.button
                  key={rest.id}
                  initial={{ opacity: 0, y: 10 }}
                  animate={{ opacity: 1, y: 0 }}
                  transition={{ delay: idx * 0.04 }}
                  onClick={() => setSelectedRestId(rest.id)}
                  className="group text-left rounded-3xl bg-white border border-warm-border overflow-hidden shadow-soft hover:shadow-elevated transition"
                >
                  <div className="h-44 overflow-hidden relative bg-stone-100">
                    <img
                      src={rest.image_url}
                      alt={rest.name}
                      className="w-full h-full object-cover group-hover:scale-105 transition duration-500"
                    />
                    <div className="absolute bottom-3 left-3 bg-white/95 backdrop-blur px-2.5 py-1 rounded-full text-xs font-bold flex items-center gap-1 shadow-sm">
                      <Star className="w-3.5 h-3.5 fill-amber-400 text-amber-400" />
                      {Number(rest.rating).toFixed(1)}
                    </div>
                    <div className="absolute bottom-3 right-3 bg-warm-ink/85 text-white px-2.5 py-1 rounded-full text-xs font-semibold flex items-center gap-1">
                      <Clock className="w-3 h-3" /> {rest.avg_prep_minutes} min
                    </div>
                  </div>
                  <div className="p-4">
                    <h3 className="font-bold text-base text-warm-ink">{rest.name}</h3>
                    <p className="text-xs text-tomato-600 font-medium mt-0.5">{rest.cuisine}</p>
                    <p className="text-xs text-warm-muted mt-1.5 line-clamp-2">{rest.description}</p>
                  </div>
                </motion.button>
              ))}
            </div>
          </>
        ) : (
          <div className="space-y-4">
            <button
              onClick={() => setSelectedRestId(null)}
              className="inline-flex items-center gap-1.5 text-sm font-semibold text-warm-muted hover:text-warm-ink"
            >
              <ArrowLeft className="w-4 h-4" /> Back to restaurants
            </button>

            {detailQuery.data && (
              <>
                <div className="rounded-3xl bg-white border border-warm-border overflow-hidden shadow-soft">
                  <img
                    src={detailQuery.data.restaurant.image_url}
                    alt={detailQuery.data.restaurant.name}
                    className="w-full h-52 object-cover"
                  />
                  <div className="p-5 flex flex-wrap justify-between gap-3">
                    <div>
                      <h2 className="text-2xl font-extrabold">{detailQuery.data.restaurant.name}</h2>
                      <p className="text-sm text-warm-muted">{detailQuery.data.restaurant.cuisine} · {detailQuery.data.restaurant.address}</p>
                    </div>
                    <div className="flex items-center gap-2 text-sm font-semibold">
                      <span className="px-3 py-1 rounded-full bg-amber-50 text-amber-700 border border-amber-200 flex items-center gap-1">
                        <Star className="w-4 h-4 fill-amber-400 text-amber-400" /> {Number(detailQuery.data.restaurant.rating).toFixed(1)}
                      </span>
                      <span className="px-3 py-1 rounded-full bg-stone-100 text-warm-ink">
                        {detailQuery.data.restaurant.avg_prep_minutes} min prep
                      </span>
                    </div>
                  </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  {detailQuery.data.menu.map((item) => {
                    const inCart = cart.find((c) => c.item.id === item.id);
                    return (
                      <div key={item.id} className="rounded-2xl bg-white border border-warm-border p-4 shadow-soft flex gap-3 justify-between">
                        <div className="flex-1">
                          <div className="flex items-center gap-1.5">
                            <span className={`w-2.5 h-2.5 rounded-sm border ${item.is_veg ? 'border-emerald-600 bg-emerald-500' : 'border-tomato-600 bg-tomato-500'}`} />
                            <h4 className="font-bold text-sm">{item.name}</h4>
                          </div>
                          <p className="text-xs text-warm-muted mt-1 line-clamp-2">{item.description}</p>
                          <p className="text-sm font-extrabold mt-2">₹{Number(item.price).toFixed(2)}</p>
                        </div>
                        <div className="flex flex-col items-end justify-between shrink-0">
                          {item.image_url && (
                            <img src={item.image_url} alt={item.name} className="w-20 h-20 rounded-xl object-cover bg-stone-100" />
                          )}
                          {inCart ? (
                            <div className="mt-2 flex items-center gap-2 rounded-full bg-tomato-500 text-white px-2 py-1 text-xs font-bold">
                              <button onClick={() => updateQty(item.id, -1)}><Minus className="w-3.5 h-3.5" /></button>
                              <span>{inCart.qty}</span>
                              <button onClick={() => updateQty(item.id, 1)}><Plus className="w-3.5 h-3.5" /></button>
                            </div>
                          ) : (
                            <button
                              onClick={() => addToCart(detailQuery.data!.restaurant, item)}
                              className="mt-2 px-3.5 py-1.5 rounded-full bg-tomato-50 hover:bg-tomato-500 hover:text-white text-tomato-600 text-xs font-bold border border-tomato-200 transition"
                            >
                              + Add
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </>
            )}
          </div>
        )}

        {/* Active order live SSE tracking panel */}
        {activeOrder && (
          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="flex items-center gap-2">
                  <span className="w-2.5 h-2.5 rounded-full bg-emerald-500 animate-pulse" />
                  <h3 className="font-bold text-lg">Live Order Tracking</h3>
                  <StatusBadge value={activeOrder.status} />
                  <StatusBadge value={activeOrder.payment_status} />
                </div>
                <p className="text-xs text-warm-muted mt-0.5 font-mono">
                  #{activeOrder.id.slice(0, 8)} · {activeOrder.restaurant_name} · ₹{Number(activeOrder.total).toFixed(2)}
                </p>
              </div>
              <div className="flex gap-2">
                {activeOrder.payment_status !== 'SUCCEEDED' && activeOrder.status === 'PLACED' && (
                  <button
                    disabled={busy}
                    onClick={() => payOrder(activeOrder.id)}
                    className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white text-xs font-bold transition"
                  >
                    <CreditCard className="w-3.5 h-3.5" /> Pay Now (Signed Webhook)
                  </button>
                )}
                {(activeOrder.status === 'PLACED' || activeOrder.status === 'ACCEPTED') && (
                  <button
                    disabled={busy}
                    onClick={() => cancelOrder(activeOrder.id)}
                    className="inline-flex items-center gap-1.5 px-3 py-2 rounded-xl border border-rose-200 text-rose-600 hover:bg-rose-50 text-xs font-bold transition"
                  >
                    <XCircle className="w-3.5 h-3.5" /> Cancel
                  </button>
                )}
              </div>
            </div>

            <div className="grid grid-cols-3 gap-3 text-center">
              <div className="rounded-2xl bg-warm-bg p-3 border border-warm-border">
                <div className="text-[11px] font-semibold text-warm-muted uppercase">ETA (Est.)</div>
                <div className="text-xl font-extrabold text-tomato-600 mt-0.5">
                  {tracking ? `${tracking.eta_minutes} min` : `${Math.ceil(activeOrder.eta_seconds / 60)} min`}
                </div>
              </div>
              <div className="rounded-2xl bg-warm-bg p-3 border border-warm-border">
                <div className="text-[11px] font-semibold text-warm-muted uppercase">Distance</div>
                <div className="text-xl font-extrabold text-warm-ink mt-0.5">
                  {tracking ? `${tracking.distance_remaining_km.toFixed(2)} km` : `${activeOrder.distance_km.toFixed(2)} km`}
                </div>
              </div>
              <div className="rounded-2xl bg-warm-bg p-3 border border-warm-border">
                <div className="text-[11px] font-semibold text-warm-muted uppercase">Rider</div>
                <div className="text-sm font-bold text-warm-ink mt-1.5">
                  {tracking?.rider_id
                    ? tracking.rider_online ? 'Assigned · Live' : 'Assigned · Offline'
                    : activeOrder.rider_id ? 'Assigned' : 'Matching...'}
                </div>
              </div>
            </div>

            <LiveMap
              center={[activeOrder.restaurant_lat, activeOrder.restaurant_lng]}
              pins={mapPins}
              routePoints={routePts}
              heightClass="h-64"
            />
            <p className="text-[11px] text-warm-muted">
              ETA method: Haversine straight-line estimate (not a road-routing engine). Stream updates live via Server-Sent Events (SSE).
            </p>
          </div>
        )}
      </div>

      {/* Right sticky sidebar: Cart + Orders + AI Support */}
      <div className="lg:col-span-4 space-y-5">
        {/* Cart */}
        <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
          <div className="flex items-center justify-between mb-3">
            <h3 className="font-bold flex items-center gap-2"><ShoppingBag className="w-4 h-4 text-tomato-500" /> Your Cart</h3>
            {cartRest && <span className="text-xs text-warm-muted font-medium">{cartRest.name}</span>}
          </div>
          {cart.length === 0 ? (
            <p className="text-xs text-warm-muted py-4 text-center">Select dishes from a restaurant to start an order.</p>
          ) : (
            <div className="space-y-3">
              {cart.map((c) => (
                <div key={c.item.id} className="flex items-center justify-between text-sm">
                  <div>
                    <p className="font-semibold text-warm-ink">{c.item.name}</p>
                    <p className="text-xs text-warm-muted">₹{Number(c.item.price).toFixed(2)} × {c.qty}</p>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <button onClick={() => updateQty(c.item.id, -1)} className="p-1 rounded-lg bg-stone-100 hover:bg-stone-200"><Minus className="w-3 h-3" /></button>
                    <span className="w-5 text-center font-bold text-xs">{c.qty}</span>
                    <button onClick={() => updateQty(c.item.id, 1)} className="p-1 rounded-lg bg-stone-100 hover:bg-stone-200"><Plus className="w-3 h-3" /></button>
                  </div>
                </div>
              ))}
              <div>
                <label className="text-[11px] font-semibold text-warm-muted flex items-center gap-1 mb-1">
                  <MapPin className="w-3 h-3" /> Delivery address
                </label>
                <input
                  value={address}
                  onChange={(e) => setAddress(e.target.value)}
                  className="w-full rounded-xl border border-warm-border px-3 py-2 text-xs"
                />
              </div>
              <div className="pt-2 border-t border-warm-border flex justify-between font-extrabold text-base">
                <span>Total</span>
                <span>₹{cartTotal.toFixed(2)}</span>
              </div>
              <button
                disabled={busy}
                onClick={() => placeOrder(true)}
                className="w-full py-2.5 rounded-xl bg-tomato-500 hover:bg-tomato-600 text-white font-bold text-sm transition disabled:opacity-60"
              >
                Place Order & Pay (Signed Webhook)
              </button>
              <button
                disabled={busy}
                onClick={() => placeOrder(false)}
                className="w-full py-2 rounded-xl border border-warm-border hover:bg-stone-50 text-xs font-semibold text-warm-muted transition"
              >
                Place Order Unpaid (test M6 payment gate)
              </button>
            </div>
          )}
        </div>

        {/* Orders list */}
        {session && (ordersQuery.data?.length || 0) > 0 && (
          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
            <h3 className="font-bold text-sm mb-3">Recent Orders</h3>
            <div className="space-y-2 max-h-56 overflow-y-auto">
              {ordersQuery.data!.map((o) => (
                <button
                  key={o.id}
                  onClick={() => setActiveOrderId(o.id)}
                  className={`w-full text-left p-3 rounded-2xl border transition ${
                    activeOrder?.id === o.id ? 'border-tomato-500 bg-tomato-50/40' : 'border-warm-border hover:bg-warm-bg'
                  }`}
                >
                  <div className="flex items-center justify-between">
                    <span className="text-xs font-bold">{o.restaurant_name}</span>
                    <StatusBadge value={o.status} />
                  </div>
                  <div className="text-[11px] text-warm-muted mt-1 flex justify-between">
                    <span className="font-mono">#{o.id.slice(0, 8)}</span>
                    <span className="font-semibold text-warm-ink">₹{Number(o.total).toFixed(2)}</span>
                  </div>
                </button>
              ))}
            </div>
          </div>
        )}

        {/* Grounded AI Support */}
        <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
          <div className="flex items-center justify-between mb-2">
            <h3 className="font-bold text-sm flex items-center gap-1.5">
              <MessageSquare className="w-4 h-4 text-tomato-500" /> AI Order Support
            </h3>
            <span className="inline-flex items-center gap-1 text-[10px] font-bold text-emerald-700 bg-emerald-50 border border-emerald-200 px-2 py-0.5 rounded-full">
              <ShieldCheck className="w-3 h-3" /> Grounded
            </span>
          </div>
          <div className="flex gap-1.5 mb-3">
            {['Where is my order?', 'Why is it late?'].map((preset) => (
              <button
                key={preset}
                type="button"
                onClick={(e) => sendSupport(e, preset)}
                className="text-[11px] px-2.5 py-1 rounded-full bg-warm-bg hover:bg-tomato-50 border border-warm-border text-warm-ink font-medium"
              >
                {preset}
              </button>
            ))}
          </div>
          <div className="space-y-2.5 max-h-52 overflow-y-auto mb-3">
            {chatHistory.map((item, i) => (
              <div key={i} className="space-y-1.5">
                <div className="ml-6 rounded-2xl bg-warm-ink text-white px-3 py-2 text-xs">{item.q}</div>
                <div className="mr-3 rounded-2xl bg-warm-bg border border-warm-border px-3 py-2 text-xs space-y-1">
                  <p className="text-warm-ink leading-relaxed">{item.resp.answer}</p>
                  <div className="flex flex-wrap gap-1 pt-1 text-[10px] text-warm-muted">
                    <span className="font-semibold flex items-center gap-0.5"><Sparkles className="w-3 h-3" /> {item.resp.mode}</span>
                    {item.resp.delay_reason && <span>· {item.resp.delay_reason}</span>}
                  </div>
                </div>
              </div>
            ))}
          </div>
          <form onSubmit={sendSupport} className="flex gap-2">
            <input
              value={chatQuestion}
              onChange={(e) => setChatQuestion(e.target.value)}
              placeholder="Ask about your order..."
              className="flex-1 rounded-xl border border-warm-border px-3 py-2 text-xs focus:outline-none focus:ring-2 focus:ring-tomato-500/30"
            />
            <button
              disabled={busy}
              type="submit"
              className="p-2 rounded-xl bg-tomato-500 hover:bg-tomato-600 text-white"
            >
              <Send className="w-4 h-4" />
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}
