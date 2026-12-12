import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import { apiClient, clearStoredAuth, getStoredUser, setStoredAuth, type StoredUser } from '../api/client';
import { GoogleSignInButton } from '../components/GoogleSignInButton';

interface AuthResponse {
  accessToken: string;
  user: StoredUser;
}

export function LoginPage() {
  const navigate = useNavigate();
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const currentUser = getStoredUser();

  const authenticate = async (endpoint: string, body: object) => {
    setErrorMsg(null);
    setLoading(true);
    try {
      const res = await apiClient.post<AuthResponse>(endpoint, body);
      setStoredAuth(res.data.accessToken, res.data.user);
      navigate('/applications');
    } catch (err) {
      const fallback = mode === 'login' ? 'Could not sign you in. Please try again.' : 'Could not create your account. Please try again.';
      if (axios.isAxiosError(err)) {
        const msg = (err.response?.data as { message?: string } | undefined)?.message;
        setErrorMsg(msg || fallback);
      } else {
        setErrorMsg(fallback);
      }
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    void authenticate(mode === 'login' ? '/auth/login' : '/auth/register', { email, password });
  };

  if (currentUser) {
    return (
      <div className="max-w-md mx-auto bg-white p-8 rounded-2xl shadow-sm border border-slate-200 space-y-4">
        <h2 className="text-xl font-bold text-slate-900">You’re signed in</h2>
        <p className="text-sm text-slate-600">
          Signed in as <span className="font-medium text-slate-900">{currentUser.email}</span>
        </p>
        <button
          type="button"
          onClick={() => {
            clearStoredAuth();
            navigate('/');
          }}
          className="bg-slate-100 hover:bg-slate-200 text-slate-800 px-4 py-2 rounded-lg text-sm font-medium"
        >
          Sign out
        </button>
      </div>
    );
  }

  return (
    <div className="max-w-md mx-auto bg-white p-8 rounded-2xl shadow-sm border border-slate-200 space-y-5">
      <div className="space-y-1 text-center">
        <h2 className="text-2xl font-bold text-slate-900">
          {mode === 'login' ? 'Welcome back' : 'Create your account'}
        </h2>
        <p className="text-sm text-slate-500">
          {mode === 'login' ? 'Sign in to see your applications.' : 'Start tracking every job you apply to.'}
        </p>
      </div>
      {errorMsg && (
        <div className="bg-red-50 border border-red-200 text-red-700 p-3 rounded-lg text-sm">
          {errorMsg}
        </div>
      )}
      <GoogleSignInButton
        mode={mode}
        onCredential={(credential) => void authenticate('/auth/google', { credential })}
      />
      <form onSubmit={handleSubmit} className="space-y-3">
        <div>
          <label className="block text-sm font-medium text-slate-700 mb-1" htmlFor="auth-email">
            Email
          </label>
          <input
            id="auth-email"
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            className="w-full border rounded-lg p-2"
          />
        </div>
        <div>
          <label className="block text-sm font-medium text-slate-700 mb-1" htmlFor="auth-password">
            Password
          </label>
          <input
            id="auth-password"
            type="password"
            required
            minLength={8}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className="w-full border rounded-lg p-2"
          />
        </div>
        <button
          type="submit"
          disabled={loading}
          className="w-full bg-brand-600 hover:bg-brand-700 text-white py-2.5 rounded-lg font-medium disabled:opacity-50"
        >
          {loading ? 'Please wait...' : mode === 'login' ? 'Sign in' : 'Create account'}
        </button>
      </form>
      <button
        type="button"
        onClick={() => {
          setErrorMsg(null);
          setMode(mode === 'login' ? 'register' : 'login');
        }}
        className="w-full text-sm text-brand-700 hover:underline"
      >
        {mode === 'login' ? 'New here? Create an account' : 'Already have an account? Sign in'}
      </button>
    </div>
  );
}
