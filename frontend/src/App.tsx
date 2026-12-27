import { useEffect, useState } from 'react';
import { Flame, LogOut, UserCircle2, ChefHat, Bike, ShieldCheck, ShoppingBag } from 'lucide-react';
import { loadSession, saveSession } from './api';
import type { AuthSession } from './types';
import { AuthModal } from './components/AuthModal';
import { CustomerView } from './views/CustomerView';
import { RestaurantView } from './views/RestaurantView';
import { RiderView } from './views/RiderView';
import { AdminView } from './views/AdminView';

type Tab = 'customer' | 'restaurant' | 'rider' | 'admin';

export function App() {
  const [session, setSession] = useState<AuthSession | null>(() => loadSession());
  const [authOpen, setAuthOpen] = useState(false);
  const [tab, setTab] = useState<Tab>('customer');
  const [toast, setToast] = useState<{ msg: string; tone: 'ok' | 'err' } | null>(null);

  useEffect(() => {
    if (!session) return;
    if (session.role === 'RESTAURANT') setTab('restaurant');
    else if (session.role === 'RIDER') setTab('rider');
    else if (session.role === 'ADMIN') setTab('admin');
    else setTab('customer');
  }, [session?.user_id, session?.role]);

  function notify(msg: string, tone: 'ok' | 'err' = 'ok') {
    setToast({ msg, tone });
    setTimeout(() => setToast((cur) => (cur?.msg === msg ? null : cur)), 4000);
  }

  function handleAuthSuccess(next: AuthSession) {
    saveSession(next);
    setSession(next);
    notify(`Signed in as ${next.full_name} (${next.role})`);
  }

  function logout() {
    saveSession(null);
    setSession(null);
    setTab('customer');
    notify('Signed out.');
  }

  const tabs: Array<{ id: Tab; label: string; icon: typeof ShoppingBag; allowed: boolean }> = [
    { id: 'customer', label: 'Order Food', icon: ShoppingBag, allowed: !session || session.role === 'CUSTOMER' || session.role === 'ADMIN' },
    { id: 'restaurant', label: 'Kitchen', icon: ChefHat, allowed: !!session && (session.role === 'RESTAURANT' || session.role === 'ADMIN') },
    { id: 'rider', label: 'Rider', icon: Bike, allowed: !!session && (session.role === 'RIDER' || session.role === 'ADMIN') },
    { id: 'admin', label: 'Admin Ops', icon: ShieldCheck, allowed: !!session && session.role === 'ADMIN' },
  ];

  return (
    <div className="min-h-screen bg-warm-bg text-warm-ink flex flex-col">
      {/* Top Navbar */}
      <header className="sticky top-0 z-40 bg-white/90 backdrop-blur border-b border-warm-border">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-4">
          <button onClick={() => setTab('customer')} className="flex items-center gap-2.5 shrink-0">
            <div className="w-9 h-9 rounded-xl bg-tomato-500 text-white flex items-center justify-center shadow-sm">
              <Flame className="w-5 h-5" />
            </div>
            <div className="text-left hidden sm:block">
              <div className="font-extrabold text-base leading-none tracking-tight">Tomato <span className="text-tomato-500">Live</span></div>
              <div className="text-[10px] text-warm-muted font-medium mt-0.5">Real-time dispatch</div>
            </div>
          </button>

          <nav className="flex items-center gap-1 overflow-x-auto">
            {tabs.filter((t) => t.allowed).map((t) => {
              const Icon = t.icon;
              const active = tab === t.id;
              return (
                <button
                  key={t.id}
                  onClick={() => setTab(t.id)}
                  className={`inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold transition whitespace-nowrap ${
                    active
                      ? 'bg-tomato-500 text-white shadow-sm'
                      : 'text-warm-muted hover:bg-stone-100 hover:text-warm-ink'
                  }`}
                >
                  <Icon className="w-3.5 h-3.5" /> {t.label}
                </button>
              );
            })}
          </nav>

          <div className="flex items-center gap-2 shrink-0">
            {session ? (
              <>
                <div className="hidden md:flex flex-col text-right leading-tight">
                  <span className="text-xs font-bold">{session.full_name}</span>
                  <span className="text-[10px] font-semibold text-tomato-600">{session.role}</span>
                </div>
                <button
                  onClick={() => setAuthOpen(true)}
                  title="Switch account"
                  className="p-2 rounded-xl border border-warm-border hover:bg-stone-50"
                >
                  <UserCircle2 className="w-4 h-4" />
                </button>
                <button
                  onClick={logout}
                  title="Sign out"
                  className="p-2 rounded-xl border border-warm-border hover:bg-rose-50 hover:text-rose-600"
                >
                  <LogOut className="w-4 h-4" />
                </button>
              </>
            ) : (
              <button
                onClick={() => setAuthOpen(true)}
                className="px-4 py-2 rounded-xl bg-warm-ink hover:bg-black text-white text-xs font-bold transition"
              >
                Sign In
              </button>
            )}
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="flex-1 max-w-7xl w-full mx-auto px-4 sm:px-6 py-6">
        {tab === 'customer' && (
          <CustomerView session={session} onRequireAuth={() => setAuthOpen(true)} notify={notify} />
        )}
        {tab === 'restaurant' && session && <RestaurantView session={session} notify={notify} />}
        {tab === 'rider' && session && <RiderView session={session} notify={notify} />}
        {tab === 'admin' && session && <AdminView />}
      </main>

      {/* Footer */}
      <footer className="border-t border-warm-border bg-white/70 py-4 mt-8">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 flex flex-wrap justify-between items-center gap-2 text-xs text-warm-muted">
          <span><b>Tomato Live</b> · From kitchen to doorstep, in real time.</span>
          <div className="flex gap-4">
            <a href="/docs" target="_blank" rel="noreferrer" className="hover:text-tomato-600 font-semibold">OpenAPI Docs (/docs)</a>
            <span>Powered by Spring Boot 3 · PostgreSQL · Redis GEO · SSE</span>
          </div>
        </div>
      </footer>

      {/* Toast */}
      {toast && (
        <div
          className={`fixed bottom-5 right-5 z-50 px-4 py-3 rounded-2xl shadow-elevated text-xs font-bold text-white ${
            toast.tone === 'err' ? 'bg-rose-600' : 'bg-warm-ink'
          }`}
        >
          {toast.msg}
        </div>
      )}

      <AuthModal open={authOpen} onClose={() => setAuthOpen(false)} onSuccess={handleAuthSuccess} />
    </div>
  );
}
export default App;
