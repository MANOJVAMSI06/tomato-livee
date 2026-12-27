import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Bike, Navigation, Power, Timer, CheckCircle2, Package } from 'lucide-react';
import { Api, extractErrorMessage } from '../api';
import type { AuthSession } from '../types';
import { LiveMap, type MapPin } from '../components/LiveMap';
import { StatusBadge } from '../components/StatusBadge';

export function RiderView({
  session,
  notify,
}: {
  session: AuthSession;
  notify: (m: string, t?: 'ok' | 'err') => void;
}) {
  const qc = useQueryClient();
  const riderId = session.actor_id || '';
  const [simulatingGps, setSimulatingGps] = useState(false);
  const [nowMs, setNowMs] = useState(Date.now());

  useEffect(() => {
    const t = setInterval(() => setNowMs(Date.now()), 1000);
    return () => clearInterval(t);
  }, []);

  const profileQuery = useQuery({
    queryKey: ['rider-profile', riderId],
    queryFn: () => Api.getRiderProfile(riderId),
    enabled: !!riderId,
    refetchInterval: 3000,
  });

  const offersQuery = useQuery({
    queryKey: ['rider-offers', riderId],
    queryFn: () => Api.getRiderOffers(riderId),
    enabled: !!riderId,
    refetchInterval: 2000,
  });

  // Live 5-second GPS ping simulator for demo
  useEffect(() => {
    if (!simulatingGps || !riderId) return;
    let lat = profileQuery.data?.lat ?? 17.4491;
    let lng = profileQuery.data?.lng ?? 78.3902;
    const ping = async () => {
      lat += (Math.random() - 0.48) * 0.0012;
      lng += (Math.random() - 0.48) * 0.0012;
      try {
        await Api.pingRiderLocation(riderId, Number(lat.toFixed(6)), Number(lng.toFixed(6)), true);
        qc.invalidateQueries({ queryKey: ['rider-profile', riderId] });
      } catch {
        // silent
      }
    };
    ping();
    const id = setInterval(ping, 5000);
    return () => clearInterval(id);
  }, [simulatingGps, riderId, qc]);

  const profile = profileQuery.data;
  const offers = offersQuery.data?.offers || [];

  async function toggleOnline() {
    if (!profile) return;
    try {
      await Api.setRiderOnline(riderId, !profile.online);
      notify(profile.online ? 'You are now offline.' : 'You are online and ready for dispatch!');
      await qc.invalidateQueries({ queryKey: ['rider-profile', riderId] });
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    }
  }

  async function acceptOffer(offerId: string) {
    try {
      await Api.acceptOffer(riderId, offerId);
      notify('Offer accepted atomically! Head to restaurant for pickup.');
      await Promise.all([
        qc.invalidateQueries({ queryKey: ['rider-offers', riderId] }),
        qc.invalidateQueries({ queryKey: ['rider-profile', riderId] }),
      ]);
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
      qc.invalidateQueries({ queryKey: ['rider-offers', riderId] });
    }
  }

  async function advanceOrder(orderId: string, status: 'PICKED_UP' | 'DELIVERED') {
    try {
      await Api.updateOrderStatus(orderId, status);
      notify(`Order marked ${status}.`);
      await qc.invalidateQueries({ queryKey: ['rider-profile', riderId] });
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    }
  }

  const pins: MapPin[] = [];
  if (profile) {
    pins.push({ id: profile.id, lat: profile.lat, lng: profile.lng, label: `${profile.name} (You)`, kind: 'rider' });
    for (const d of profile.active_deliveries) {
      pins.push({ id: d.id, lat: d.delivery_lat, lng: d.delivery_lng, label: `Drop #${d.id.slice(0, 6)}`, kind: 'customer' });
    }
  }

  return (
    <div className="space-y-6">
      <div className="rounded-3xl bg-white border border-warm-border p-6 shadow-soft flex flex-wrap items-center justify-between gap-4">
        <div className="flex items-center gap-3">
          <div className="w-11 h-11 rounded-2xl bg-emerald-50 text-emerald-600 flex items-center justify-center">
            <Bike className="w-6 h-6" />
          </div>
          <div>
            <h1 className="text-2xl font-extrabold">{profile?.name || 'Rider Cockpit'}</h1>
            <p className="text-sm text-warm-muted">
              Capacity: <b>{profile?.active_orders ?? 0} / {profile?.capacity ?? 2}</b> active orders · 30s offer window
            </p>
          </div>
        </div>
        <div className="flex gap-2">
          <button
            onClick={() => setSimulatingGps((v) => !v)}
            className={`px-4 py-2 rounded-xl text-xs font-bold border inline-flex items-center gap-1.5 transition ${
              simulatingGps ? 'bg-indigo-600 text-white border-indigo-600' : 'bg-white border-warm-border text-warm-ink hover:bg-stone-50'
            }`}
          >
            <Navigation className="w-3.5 h-3.5" /> {simulatingGps ? 'Stop 5s GPS Sim' : 'Start 5s GPS Sim'}
          </button>
          <button
            onClick={toggleOnline}
            className={`px-4 py-2 rounded-xl text-xs font-bold inline-flex items-center gap-1.5 transition ${
              profile?.online ? 'bg-emerald-600 text-white hover:bg-emerald-700' : 'bg-stone-800 text-white hover:bg-stone-900'
            }`}
          >
            <Power className="w-3.5 h-3.5" /> {profile?.online ? 'Online' : 'Offline'}
          </button>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <div className="lg:col-span-7 space-y-5">
          {/* Incoming offers */}
          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft space-y-3">
            <h3 className="font-bold flex items-center gap-2"><Timer className="w-4 h-4 text-tomato-500" /> Incoming Dispatch Offers ({offers.length})</h3>
            {offers.length === 0 ? (
              <p className="text-xs text-warm-muted py-6 text-center">No active offers. Stay online and pinging GPS to receive orders.</p>
            ) : (
              offers.map((offer) => {
                const secsLeft = Math.max(0, Math.round((new Date(offer.expires_at).getTime() - nowMs) / 1000));
                const pct = Math.min(100, (secsLeft / 30) * 100);
                return (
                  <div key={offer.offer_id} className="rounded-2xl border-2 border-tomato-200 bg-tomato-50/40 p-4 space-y-3">
                    <div className="flex items-start justify-between">
                      <div>
                        <p className="font-extrabold text-sm">{offer.restaurant_name}</p>
                        <p className="text-xs text-warm-muted font-mono">
                          Order #{offer.order_id.slice(0, 8)} · {offer.distance_km.toFixed(2)} km away · ₹{Number(offer.order_total).toFixed(2)}
                        </p>
                      </div>
                      <span className="px-2.5 py-1 rounded-full bg-tomato-500 text-white text-xs font-extrabold tabular-nums">
                        {secsLeft}s
                      </span>
                    </div>
                    <div className="h-1.5 w-full rounded-full bg-tomato-100 overflow-hidden">
                      <div className="h-full bg-tomato-500 transition-all duration-1000" style={{ width: `${pct}%` }} />
                    </div>
                    <div className="flex items-center justify-between">
                      <span className="text-[11px] font-semibold text-tomato-700">
                        {offer.is_batched ? 'Batched Route · ' : ''}Surge {Number(offer.surge_multiplier).toFixed(2)}×
                      </span>
                      <button
                        disabled={secsLeft <= 0}
                        onClick={() => acceptOffer(offer.offer_id)}
                        className="px-4 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white text-xs font-bold disabled:opacity-50"
                      >
                        Accept Delivery
                      </button>
                    </div>
                  </div>
                );
              })
            )}
          </div>

          {/* Active deliveries */}
          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft space-y-3">
            <h3 className="font-bold flex items-center gap-2"><Package className="w-4 h-4 text-indigo-500" /> Active Deliveries</h3>
            {!profile?.active_deliveries.length ? (
              <p className="text-xs text-warm-muted py-4 text-center">You have no active deliveries right now.</p>
            ) : (
              profile.active_deliveries.map((d) => (
                <div key={d.id} className="rounded-2xl border border-warm-border p-4 flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-mono text-xs font-bold">#{d.id.slice(0, 8)}</span>
                      <StatusBadge value={d.status} />
                    </div>
                    <p className="text-xs text-warm-muted mt-1">{d.delivery_address || 'Delivery pin'} · ₹{Number(d.total).toFixed(2)}</p>
                  </div>
                  <div className="flex gap-2">
                    {d.status === 'READY' && (
                      <button
                        onClick={() => advanceOrder(d.id, 'PICKED_UP')}
                        className="px-3.5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-bold"
                      >
                        Confirm Pickup
                      </button>
                    )}
                    {d.status === 'PICKED_UP' && (
                      <button
                        onClick={() => advanceOrder(d.id, 'DELIVERED')}
                        className="px-3.5 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white text-xs font-bold inline-flex items-center gap-1"
                      >
                        <CheckCircle2 className="w-3.5 h-3.5" /> Mark Delivered
                      </button>
                    )}
                  </div>
                </div>
              ))
            )}
          </div>
        </div>

        <div className="lg:col-span-5">
          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft space-y-3">
            <h3 className="font-bold text-sm">Live GPS Position</h3>
            <LiveMap
              center={[profile?.lat ?? 17.4483, profile?.lng ?? 78.3915]}
              pins={pins}
              heightClass="h-80"
            />
            <p className="text-[11px] text-warm-muted font-mono">
              lat: {profile?.lat?.toFixed(5) ?? '—'} · lng: {profile?.lng?.toFixed(5) ?? '—'} · silent &gt;60s → offline
            </p>
          </div>
        </div>
      </div>
    </div>
  );
}
