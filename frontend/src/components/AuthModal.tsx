import { useState } from 'react';
import { X, Flame } from 'lucide-react';
import { Api, extractErrorMessage } from '../api';
import type { AuthSession, Role } from '../types';

interface AuthModalProps {
  open: boolean;
  onClose: () => void;
  onSuccess: (session: AuthSession) => void;
}

const DEMO_ACCOUNTS = [
  { label: 'Customer', email: 'customer@tomatolive.app', role: 'CUSTOMER' },
  { label: 'Restaurant', email: 'restaurant@tomatolive.app', role: 'RESTAURANT' },
  { label: 'Rider', email: 'rider@tomatolive.app', role: 'RIDER' },
  { label: 'Admin Ops', email: 'admin@tomatolive.app', role: 'ADMIN' },
];

export function AuthModal({ open, onClose, onSuccess }: AuthModalProps) {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('customer@tomatolive.app');
  const [password, setPassword] = useState('Tomato123!');
  const [fullName, setFullName] = useState('');
  const [role, setRole] = useState<Role>('CUSTOMER');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  if (!open) return null;

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    setLoading(true);
    try {
      const session =
        mode === 'login'
          ? await Api.login(email, password)
          : await Api.register({ email, password, full_name: fullName, role });
      onSuccess(session);
      onClose();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }

  async function quickLogin(demoEmail: string) {
    setError(null);
    setLoading(true);
    try {
      const session = await Api.login(demoEmail, 'Tomato123!');
      onSuccess(session);
      onClose();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 backdrop-blur-[2px] p-4">
      <div className="w-full max-w-md rounded-3xl bg-white shadow-elevated border border-warm-border p-6 relative">
        <button
          onClick={onClose}
          className="absolute right-4 top-4 p-1.5 rounded-full hover:bg-stone-100 text-warm-muted"
        >
          <X className="w-5 h-5" />
        </button>

        <div className="flex items-center gap-2.5 mb-5">
          <div className="w-9 h-9 rounded-xl bg-tomato-500 text-white flex items-center justify-center">
            <Flame className="w-5 h-5" />
          </div>
          <div>
            <h2 className="text-lg font-bold leading-tight">Sign in to Tomato Live</h2>
            <p className="text-xs text-warm-muted">From kitchen to doorstep, in real time.</p>
          </div>
        </div>

        <div className="grid grid-cols-2 gap-1 p-1 rounded-xl bg-stone-100 mb-4">
          <button
            type="button"
            onClick={() => setMode('login')}
            className={`py-1.5 text-sm font-semibold rounded-lg transition ${
              mode === 'login' ? 'bg-white shadow-sm text-warm-ink' : 'text-warm-muted'
            }`}
          >
            Login
          </button>
          <button
            type="button"
            onClick={() => setMode('register')}
            className={`py-1.5 text-sm font-semibold rounded-lg transition ${
              mode === 'register' ? 'bg-white shadow-sm text-warm-ink' : 'text-warm-muted'
            }`}
          >
            Create Account
          </button>
        </div>

        {error && (
          <div className="mb-3 rounded-xl bg-rose-50 border border-rose-200 px-3 py-2 text-xs text-rose-700 font-medium">
            {error}
          </div>
        )}

        <form onSubmit={submit} className="space-y-3">
          {mode === 'register' && (
            <>
              <div>
                <label className="text-xs font-semibold text-warm-muted">Full Name</label>
                <input
                  required
                  value={fullName}
                  onChange={(e) => setFullName(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-warm-border px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-tomato-500/30"
                  placeholder="Your name"
                />
              </div>
              <div>
                <label className="text-xs font-semibold text-warm-muted">Role</label>
                <select
                  value={role}
                  onChange={(e) => setRole(e.target.value as Role)}
                  className="mt-1 w-full rounded-xl border border-warm-border px-3 py-2 text-sm bg-white"
                >
                  <option value="CUSTOMER">Customer</option>
                  <option value="RESTAURANT">Restaurant Partner</option>
                  <option value="RIDER">Delivery Rider</option>
                </select>
              </div>
            </>
          )}
          <div>
            <label className="text-xs font-semibold text-warm-muted">Email</label>
            <input
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="mt-1 w-full rounded-xl border border-warm-border px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-tomato-500/30"
            />
          </div>
          <div>
            <label className="text-xs font-semibold text-warm-muted">Password</label>
            <input
              type="password"
              required
              minLength={6}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="mt-1 w-full rounded-xl border border-warm-border px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-tomato-500/30"
            />
          </div>
          <button
            disabled={loading}
            type="submit"
            className="w-full py-2.5 rounded-xl bg-tomato-500 hover:bg-tomato-600 text-white font-semibold text-sm transition disabled:opacity-60"
          >
            {loading ? 'Please wait...' : mode === 'login' ? 'Sign In' : 'Create Account'}
          </button>
        </form>

        <div className="mt-5 pt-4 border-t border-warm-border">
          <p className="text-xs font-semibold text-warm-muted mb-2">Quick demo sign-in (password: Tomato123!)</p>
          <div className="grid grid-cols-2 gap-2">
            {DEMO_ACCOUNTS.map((acc) => (
              <button
                key={acc.email}
                disabled={loading}
                onClick={() => quickLogin(acc.email)}
                className="text-left px-3 py-2 rounded-xl border border-warm-border hover:border-tomato-200 hover:bg-tomato-50/60 transition"
              >
                <div className="text-xs font-bold text-warm-ink">{acc.label}</div>
                <div className="text-[11px] text-warm-muted truncate">{acc.email}</div>
              </button>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
