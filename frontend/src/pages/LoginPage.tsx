import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import { apiClient, clearStoredAuth, getStoredUser, setStoredAuth, type StoredUser } from '../api/client';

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

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setLoading(true);
    try {
      const endpoint = mode === 'login' ? '/auth/login' : '/auth/register';
      const res = await apiClient.post<AuthResponse>(endpoint, { email, password });
      setStoredAuth(res.data.accessToken, res.data.user);
      navigate('/ask');
    } catch (err) {
      if (axios.isAxiosError(err)) {
        const msg = (err.response?.data as { message?: string } | undefined)?.message;
        setErrorMsg(msg || 'Authentication failed');
      } else {
        setErrorMsg('Authentication failed');
      }
    } finally {
      setLoading(false);
    }
  };

  if (currentUser) {
    return (
      <div className="max-w-md mx-auto bg-white p-6 rounded-lg shadow space-y-4">
        <h2 className="text-xl font-bold">Signed In</h2>
        <p className="text-sm text-gray-600">
          Email: <span className="font-medium">{currentUser.email}</span> ({currentUser.role})
        </p>
        <button
          type="button"
          onClick={() => {
            clearStoredAuth();
            navigate('/');
          }}
          className="bg-gray-200 hover:bg-gray-300 text-gray-800 px-4 py-2 rounded text-sm font-medium"
        >
          Sign Out
        </button>
      </div>
    );
  }

  return (
    <div className="max-w-md mx-auto bg-white p-6 rounded-lg shadow space-y-4">
      <h2 className="text-2xl font-bold">{mode === 'login' ? 'Sign In' : 'Create Account'}</h2>
      {errorMsg && (
        <div className="bg-red-50 border border-red-200 text-red-700 p-3 rounded text-sm">
          {errorMsg}
        </div>
      )}
      <form onSubmit={(e) => void handleSubmit(e)} className="space-y-3">
        <div>
          <label className="block text-sm font-medium text-gray-700 mb-1" htmlFor="auth-email">
            Email
          </label>
          <input
            id="auth-email"
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            className="w-full border rounded p-2"
          />
        </div>
        <div>
          <label className="block text-sm font-medium text-gray-700 mb-1" htmlFor="auth-password">
            Password
          </label>
          <input
            id="auth-password"
            type="password"
            required
            minLength={8}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className="w-full border rounded p-2"
          />
        </div>
        <button
          type="submit"
          disabled={loading}
          className="w-full bg-indigo-600 text-white py-2 rounded font-medium disabled:opacity-50"
        >
          {loading ? 'Submitting...' : mode === 'login' ? 'Sign In' : 'Register'}
        </button>
      </form>
      <button
        type="button"
        onClick={() => setMode(mode === 'login' ? 'register' : 'login')}
        className="text-sm text-indigo-600 hover:underline"
      >
        {mode === 'login' ? 'Need an account? Register' : 'Already have an account? Sign in'}
      </button>
    </div>
  );
}
