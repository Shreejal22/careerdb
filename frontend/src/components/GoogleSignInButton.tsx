import { useEffect, useRef, useState } from 'react';
import { apiClient } from '../api/client';

interface GoogleCredentialResponse {
  credential: string;
}

interface GoogleIdApi {
  initialize: (config: { client_id: string; callback: (res: GoogleCredentialResponse) => void }) => void;
  renderButton: (parent: HTMLElement, options: Record<string, string | number>) => void;
}

declare global {
  interface Window {
    google?: { accounts: { id: GoogleIdApi } };
  }
}

const GSI_SRC = 'https://accounts.google.com/gsi/client';

function loadGoogleScript(): Promise<void> {
  if (window.google?.accounts?.id) return Promise.resolve();
  return new Promise((resolve, reject) => {
    const existing = document.querySelector<HTMLScriptElement>(`script[src="${GSI_SRC}"]`);
    const script = existing ?? document.createElement('script');
    script.addEventListener('load', () => resolve());
    script.addEventListener('error', () => reject(new Error('Could not load Google sign-in')));
    if (!existing) {
      script.src = GSI_SRC;
      script.async = true;
      document.head.appendChild(script);
    }
  });
}

interface Props {
  mode: 'login' | 'register';
  onCredential: (credential: string) => void;
}

export function GoogleSignInButton({ mode, onCredential }: Props) {
  const containerRef = useRef<HTMLDivElement>(null);
  const callbackRef = useRef(onCredential);
  const [clientId, setClientId] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);

  callbackRef.current = onCredential;

  useEffect(() => {
    apiClient
      .get<{ enabled: boolean; clientId?: string }>('/auth/google/config')
      .then((res) => setClientId(res.data.enabled && res.data.clientId ? res.data.clientId : null))
      .catch(() => setClientId(null));
  }, []);

  useEffect(() => {
    if (!clientId) return;
    let cancelled = false;
    loadGoogleScript()
      .then(() => {
        const api = window.google?.accounts.id;
        if (cancelled || !api || !containerRef.current) return;
        api.initialize({ client_id: clientId, callback: (res) => callbackRef.current(res.credential) });
        containerRef.current.innerHTML = '';
        api.renderButton(containerRef.current, {
          theme: 'outline',
          size: 'large',
          shape: 'pill',
          width: 320,
          text: mode === 'register' ? 'signup_with' : 'signin_with',
        });
      })
      .catch(() => setFailed(true));
    return () => {
      cancelled = true;
    };
  }, [clientId, mode]);

  if (!clientId || failed) return null;

  return (
    <>
      <div ref={containerRef} className="flex justify-center min-h-[44px]" />
      <div className="flex items-center gap-3 text-xs text-slate-400">
        <div className="h-px flex-1 bg-slate-200" />
        or use email
        <div className="h-px flex-1 bg-slate-200" />
      </div>
    </>
  );
}
