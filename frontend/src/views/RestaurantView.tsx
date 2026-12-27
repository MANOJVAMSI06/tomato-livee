import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ChefHat, CheckCircle2, Flame, Clock, XCircle } from 'lucide-react';
import { Api, extractErrorMessage } from '../api';
import type { AuthSession, Order } from '../types';
import { StatusBadge } from '../components/StatusBadge';

export function RestaurantView({
  session,
  notify,
}: {
  session: AuthSession;
  notify: (m: string, t?: 'ok' | 'err') => void;
}) {
  const qc = useQueryClient();
  const ordersQuery = useQuery({
    queryKey: ['orders', session.user_id],
    queryFn: () => Api.listOrders(),
    refetchInterval: 3000,
  });

  const orders = ordersQuery.data || [];
  const placed = orders.filter((o) => o.status === 'PLACED');
  const preparing = orders.filter((o) => o.status === 'ACCEPTED');
  const readyOrDone = orders.filter((o) => o.status === 'READY' || o.status === 'PICKED_UP' || o.status === 'DELIVERED');

  async function transition(orderId: string, status: string, reason?: string) {
    try {
      await Api.updateOrderStatus(orderId, status, reason);
      notify(
        status === 'READY'
          ? 'Marked READY! Async dispatch worker is matching the nearest rider.'
          : `Order updated to ${status}.`
      );
      await qc.invalidateQueries({ queryKey: ['orders'] });
    } catch (err) {
      notify(extractErrorMessage(err), 'err');
    }
  }

  function OrderCard({ order }: { order: Order }) {
    return (
      <div className="rounded-2xl bg-white border border-warm-border p-4 shadow-soft space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <span className="font-mono text-xs font-bold text-warm-ink">#{order.id.slice(0, 8)}</span>
          <div className="flex gap-1.5">
            <StatusBadge value={order.payment_status} />
            <StatusBadge value={order.status} />
          </div>
        </div>
        <div className="text-xs text-warm-muted space-y-0.5">
          {order.items.map((it, idx) => (
            <div key={idx} className="flex justify-between">
              <span>{it.quantity}× {it.name}</span>
              <span className="font-medium text-warm-ink">₹{(Number(it.unit_price) * it.quantity).toFixed(2)}</span>
            </div>
          ))}
        </div>
        <div className="flex items-center justify-between pt-2 border-t border-warm-border">
          <span className="font-extrabold text-sm">₹{Number(order.total).toFixed(2)}</span>
          <div className="flex gap-1.5">
            {order.status === 'PLACED' && (
              <>
                <button
                  onClick={() => transition(order.id, 'ACCEPTED')}
                  className="px-3 py-1.5 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-bold"
                >
                  Accept
                </button>
                <button
                  onClick={() => transition(order.id, 'CANCELLED', 'Kitchen unavailable')}
                  className="px-2.5 py-1.5 rounded-xl border border-rose-200 text-rose-600 text-xs font-bold"
                >
                  <XCircle className="w-3.5 h-3.5" />
                </button>
              </>
            )}
            {order.status === 'ACCEPTED' && (
              <button
                onClick={() => transition(order.id, 'READY')}
                className="px-3 py-1.5 rounded-xl bg-tomato-500 hover:bg-tomato-600 text-white text-xs font-bold inline-flex items-center gap-1"
              >
                <Flame className="w-3.5 h-3.5" /> Mark Ready
              </button>
            )}
          </div>
        </div>
        {order.rider_id && (
          <p className="text-[11px] text-emerald-700 font-semibold">
            Rider assigned ({order.rider_id.slice(0, 8)}){order.is_batched ? ' · Batched' : ''}
          </p>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div className="rounded-3xl bg-white border border-warm-border p-6 shadow-soft flex flex-wrap items-center justify-between gap-4">
        <div className="flex items-center gap-3">
          <div className="w-11 h-11 rounded-2xl bg-tomato-50 text-tomato-600 flex items-center justify-center">
            <ChefHat className="w-6 h-6" />
          </div>
          <div>
            <h1 className="text-2xl font-extrabold">Kitchen Dispatch Board</h1>
            <p className="text-sm text-warm-muted">Marking an order READY atomically enqueues a durable dispatch job.</p>
          </div>
        </div>
        <div className="flex gap-3">
          <div className="px-4 py-2 rounded-2xl bg-amber-50 border border-amber-200 text-center">
            <div className="text-[11px] font-bold text-amber-700 uppercase">Incoming</div>
            <div className="text-xl font-extrabold text-amber-900">{placed.length}</div>
          </div>
          <div className="px-4 py-2 rounded-2xl bg-blue-50 border border-blue-200 text-center">
            <div className="text-[11px] font-bold text-blue-700 uppercase">Cooking</div>
            <div className="text-xl font-extrabold text-blue-900">{preparing.length}</div>
          </div>
          <div className="px-4 py-2 rounded-2xl bg-emerald-50 border border-emerald-200 text-center">
            <div className="text-[11px] font-bold text-emerald-700 uppercase">Ready / Done</div>
            <div className="text-xl font-extrabold text-emerald-900">{readyOrDone.length}</div>
          </div>
        </div>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-3 gap-5">
        <div className="space-y-3">
          <h3 className="font-bold text-sm flex items-center gap-1.5 text-amber-700">
            <Clock className="w-4 h-4" /> Incoming Orders ({placed.length})
          </h3>
          {placed.length === 0 ? (
            <div className="rounded-2xl border border-dashed border-warm-border p-6 text-center text-xs text-warm-muted">No new orders waiting.</div>
          ) : placed.map((o) => <OrderCard key={o.id} order={o} />)}
        </div>

        <div className="space-y-3">
          <h3 className="font-bold text-sm flex items-center gap-1.5 text-blue-700">
            <Flame className="w-4 h-4" /> Preparing ({preparing.length})
          </h3>
          {preparing.length === 0 ? (
            <div className="rounded-2xl border border-dashed border-warm-border p-6 text-center text-xs text-warm-muted">Kitchen queue is clear.</div>
          ) : preparing.map((o) => <OrderCard key={o.id} order={o} />)}
        </div>

        <div className="space-y-3">
          <h3 className="font-bold text-sm flex items-center gap-1.5 text-emerald-700">
            <CheckCircle2 className="w-4 h-4" /> Ready & Dispatched ({readyOrDone.length})
          </h3>
          {readyOrDone.length === 0 ? (
            <div className="rounded-2xl border border-dashed border-warm-border p-6 text-center text-xs text-warm-muted">Dispatched orders appear here.</div>
          ) : readyOrDone.map((o) => <OrderCard key={o.id} order={o} />)}
        </div>
      </div>
    </div>
  );
}
