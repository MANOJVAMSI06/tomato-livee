import { useQuery } from '@tanstack/react-query';
import { BarChart, Bar, XAxis, YAxis, Tooltip, ResponsiveContainer, Cell } from 'recharts';
import { Activity, ShieldCheck, Zap, Clock, Users, AlertTriangle } from 'lucide-react';
import { Api } from '../api';
import { LiveMap, type MapPin } from '../components/LiveMap';

const BAR_COLORS = ['#e23744', '#16a34a', '#2563eb', '#f59e0b', '#7c3aed', '#64748b'];

export function AdminView() {
  const overviewQuery = useQuery({
    queryKey: ['admin-overview'],
    queryFn: () => Api.getAdminOverview(),
    refetchInterval: 4000,
  });

  const data = overviewQuery.data;
  const m = data?.metrics;

  const pins: MapPin[] = [
    ...(data?.restaurants || []).map((r) => ({ id: `r-${r.id}`, lat: r.lat, lng: r.lng, label: r.name, kind: 'restaurant' as const })),
    ...(data?.riders || []).map((r) => ({
      id: `d-${r.id}`,
      lat: r.lat,
      lng: r.lng,
      label: `${r.name} (${r.active_orders}/${r.capacity})`,
      kind: 'rider' as const,
    })),
  ];

  const offerChartData = [
    { name: 'Accepted', count: m?.accepted_offers ?? 0 },
    { name: 'Pending', count: m?.pending_offers ?? 0 },
    { name: 'Timed Out', count: m?.expired_offers ?? 0 },
  ];

  const delayChartData = Object.entries(data?.delay_breakdown || {}).map(([code, count]) => ({
    name: code.replace(/_/g, ' '),
    count,
  }));

  const kpis = [
    { label: 'Online Riders', value: `${m?.online_riders ?? 0} / ${m?.total_riders ?? 0}`, icon: Users, sub: `${m?.offline_riders ?? 0} offline (>60s)` },
    { label: 'Active Orders', value: m?.active_orders ?? 0, icon: Activity, sub: `${m?.unassigned_ready_orders ?? 0} unassigned READY` },
    { label: 'Avg Dispatch Latency', value: `${m?.avg_dispatch_latency_sec ?? 0}s`, icon: Clock, sub: `${m?.pending_dispatch_jobs ?? 0} jobs queued` },
    { label: 'Capacity Utilization', value: `${m?.capacity_utilization_pct ?? 0}%`, icon: Zap, sub: `Surge ${Number(m?.surge_multiplier ?? 1).toFixed(2)}×` },
    { label: 'Offer Accept Rate', value: `${m?.offer_acceptance_rate_pct ?? 0}%`, icon: ShieldCheck, sub: `${m?.offer_timeout_rate_pct ?? 0}% timed out` },
    { label: 'Active SSE Streams', value: m?.active_sse_streams ?? 0, icon: AlertTriangle, sub: `${m?.delivered_orders ?? 0} delivered total` },
  ];

  return (
    <div className="space-y-6">
      <div className="grid grid-cols-2 md:grid-cols-3 xl:grid-cols-6 gap-3">
        {kpis.map((kpi) => {
          const Icon = kpi.icon;
          return (
            <div key={kpi.label} className="rounded-2xl bg-white border border-warm-border p-4 shadow-soft">
              <div className="flex items-center justify-between text-warm-muted mb-1">
                <span className="text-[11px] font-semibold uppercase tracking-wide">{kpi.label}</span>
                <Icon className="w-4 h-4 text-tomato-500" />
              </div>
              <div className="text-2xl font-extrabold text-warm-ink">{kpi.value}</div>
              <div className="text-[11px] text-warm-muted mt-0.5">{kpi.sub}</div>
            </div>
          );
        })}
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <div className="lg:col-span-7 rounded-3xl bg-white border border-warm-border p-5 shadow-soft space-y-3">
          <div className="flex justify-between items-center">
            <h3 className="font-bold">Live City Fleet Map</h3>
            <span className="text-xs text-warm-muted">R = Restaurant · B = Online Rider</span>
          </div>
          <LiveMap center={[17.4483, 78.3915]} zoom={13} pins={pins} heightClass="h-80" />
        </div>

        <div className="lg:col-span-5 space-y-5">
          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
            <h3 className="font-bold text-sm mb-3">Dispatch Offer Outcomes</h3>
            <div className="h-36">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={offerChartData}>
                  <XAxis dataKey="name" tick={{ fontSize: 11 }} />
                  <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                  <Tooltip />
                  <Bar dataKey="count" radius={[8, 8, 0, 0]}>
                    {offerChartData.map((_, i) => (
                      <Cell key={i} fill={i === 0 ? '#16a34a' : i === 1 ? '#2563eb' : '#e23744'} />
                    ))}
                  </Bar>
                </BarChart>
              </ResponsiveContainer>
            </div>
          </div>

          <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
            <h3 className="font-bold text-sm mb-3">Delay Reason Classifications</h3>
            {delayChartData.length === 0 ? (
              <p className="text-xs text-warm-muted py-6 text-center">No active orders to classify.</p>
            ) : (
              <div className="h-36">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={delayChartData}>
                    <XAxis dataKey="name" tick={{ fontSize: 9 }} interval={0} />
                    <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                    <Tooltip />
                    <Bar dataKey="count" radius={[8, 8, 0, 0]}>
                      {delayChartData.map((_, i) => (
                        <Cell key={i} fill={BAR_COLORS[i % BAR_COLORS.length]} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            )}
          </div>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
          <h3 className="font-bold text-sm mb-3">Operational Event Timeline</h3>
          <div className="space-y-2 max-h-64 overflow-y-auto">
            {(data?.timeline || []).map((ev) => (
              <div key={ev.id} className="rounded-xl bg-warm-bg border border-warm-border px-3 py-2 text-xs">
                <div className="flex justify-between font-bold">
                  <span className={ev.severity === 'WARN' ? 'text-amber-700' : 'text-warm-ink'}>{ev.event_type}</span>
                  <span className="text-[10px] font-normal text-warm-muted">{new Date(ev.created_at).toLocaleTimeString()}</span>
                </div>
                <p className="text-warm-muted mt-0.5">{ev.message}</p>
              </div>
            ))}
          </div>
        </div>

        <div className="rounded-3xl bg-white border border-warm-border p-5 shadow-soft">
          <h3 className="font-bold text-sm mb-3">Verified Payment Webhooks</h3>
          {(data?.recent_payments || []).length === 0 ? (
            <p className="text-xs text-warm-muted py-6 text-center">No payment webhooks processed yet.</p>
          ) : (
            <div className="space-y-2 max-h-64 overflow-y-auto">
              {data!.recent_payments.map((pe) => (
                <div key={pe.event_id} className="rounded-xl bg-warm-bg border border-warm-border px-3 py-2 text-xs flex justify-between items-center">
                  <div>
                    <div className="font-mono font-bold">{pe.event_id}</div>
                    <div className="text-[11px] text-warm-muted">Order #{pe.order_id.slice(0, 8)} · {pe.event_type}</div>
                  </div>
                  <div className="text-right">
                    <div className="font-extrabold">₹{Number(pe.amount).toFixed(2)}</div>
                    <div className="text-[10px] font-bold text-emerald-700">{pe.status}</div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
