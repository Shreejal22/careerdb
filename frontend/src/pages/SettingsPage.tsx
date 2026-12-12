import { useState } from 'react';
import { Navigate, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import axios from 'axios';
import { apiClient, getStoredToken } from '../api/client';

interface GmailStatus {
  connected: boolean;
  oauthConfigured?: boolean;
  provider?: string;
  scope?: string;
  autoLogApplications?: boolean;
  connectedAt?: string;
  lastSyncAt?: string;
  signalCount?: number;
}

interface ExtensionTokenRow {
  id: string;
  label: string;
  created_at: string;
  revoked_at: string | null;
}

interface SyncResult {
  fetchedMessages: number;
  jobMessagesInspected: number;
  autoUpdatedCount: number;
  queuedForReviewCount: number;
}

export function SettingsPage() {
  const token = getStoredToken();
  const queryClient = useQueryClient();
  const [searchParams] = useSearchParams();
  const [tokenLabel, setTokenLabel] = useState('Chrome Extension');
  const [newToken, setNewToken] = useState<string | null>(null);
  const [gmailMsg, setGmailMsg] = useState<string | null>(
    searchParams.get('gmail') === 'connected' ? 'Gmail connected successfully.' : null,
  );
  const [gmailError, setGmailError] = useState<string | null>(null);

  const { data: gmailStatus } = useQuery<GmailStatus>({
    queryKey: ['gmail-status'],
    queryFn: () => apiClient.get<GmailStatus>('/integrations/gmail/status').then((r) => r.data),
    enabled: !!token,
  });

  const { data: extTokens } = useQuery<ExtensionTokenRow[]>({
    queryKey: ['extension-tokens'],
    queryFn: () => apiClient.get<ExtensionTokenRow[]>('/extension/tokens').then((r) => r.data),
    enabled: !!token,
  });

  const connectGmailMutation = useMutation({
    mutationFn: () =>
      apiClient.get<{ authorizationUrl: string }>('/integrations/gmail/authorize').then((r) => r.data),
    onSuccess: (data) => {
      window.location.href = data.authorizationUrl;
    },
    onError: (err) => {
      if (axios.isAxiosError(err)) {
        const msg = err.response?.data as { message?: string; detail?: string } | undefined;
        setGmailError(msg?.message || msg?.detail || 'Google OAuth is not configured on the backend.');
      } else {
        setGmailError('Failed to start Gmail connection.');
      }
    },
  });

  const syncGmailMutation = useMutation({
    mutationFn: () => apiClient.post<SyncResult>('/integrations/gmail/sync').then((r) => r.data),
    onSuccess: (res) => {
      setGmailError(null);
      setGmailMsg(
        `Synced ${res.fetchedMessages} emails (${res.jobMessagesInspected} job-related): ${res.autoUpdatedCount} auto-updated, ${res.queuedForReviewCount} sent to Review Queue.`,
      );
      void queryClient.invalidateQueries({ queryKey: ['gmail-status'] });
      void queryClient.invalidateQueries({ queryKey: ['review-queue'] });
      void queryClient.invalidateQueries({ queryKey: ['applications'] });
    },
    onError: () => {
      setGmailError('Gmail sync failed. Check server logs or reconnect.');
    },
  });

  const disconnectGmailMutation = useMutation({
    mutationFn: () => apiClient.delete('/integrations/gmail'),
    onSuccess: () => {
      setGmailError(null);
      setGmailMsg('Gmail disconnected and all derived email signals deleted.');
      void queryClient.invalidateQueries({ queryKey: ['gmail-status'] });
      void queryClient.invalidateQueries({ queryKey: ['review-queue'] });
    },
  });

  const updatePrefsMutation = useMutation({
    mutationFn: (autoLogApplications: boolean) =>
      apiClient.patch('/integrations/gmail/preferences', { autoLogApplications }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['gmail-status'] });
    },
  });

  const createTokenMutation = useMutation({
    mutationFn: (label: string) =>
      apiClient.post<{ id: string; label: string; token: string }>('/extension/token', { label }).then((r) => r.data),
    onSuccess: (res) => {
      setNewToken(res.token);
      void queryClient.invalidateQueries({ queryKey: ['extension-tokens'] });
    },
  });

  const revokeTokenMutation = useMutation({
    mutationFn: (tokenId?: string) =>
      apiClient.delete('/extension/token', { params: tokenId ? { tokenId } : undefined }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['extension-tokens'] });
    },
  });

  if (!token) {
    return <Navigate to="/login" replace />;
  }

  return (
    <div className="space-y-6">
      <div className="bg-white p-5 rounded-lg shadow space-y-4">
        <div>
          <h2 className="text-xl font-bold text-gray-900">Gmail Automatic Status Updates</h2>
          <p className="text-xs text-gray-500">
            Connect Gmail (read-only) to detect interview invites, rejections, offers, and receipt confirmations automatically in the background (every 10 minutes or on Sync Now). CareerDB hashes message IDs and never stores email subjects or bodies.
          </p>
        </div>

        {gmailMsg && (
          <div className="bg-green-50 border border-green-200 text-green-800 p-3 rounded text-xs">
            {gmailMsg}
          </div>
        )}
        {gmailError && (
          <div className="bg-amber-50 border border-amber-200 text-amber-800 p-3 rounded text-xs">
            {gmailError}
          </div>
        )}

        {gmailStatus?.connected ? (
          <div className="space-y-3">
            <div className="text-sm text-gray-700 space-y-1">
              <div>
                Status: <span className="font-semibold text-green-700">Connected</span> (scope:{' '}
                <code className="text-xs bg-gray-100 px-1 rounded">{gmailStatus.scope}</code>)
              </div>
              <div className="text-xs text-gray-500">
                Processed signals: {gmailStatus.signalCount ?? 0}
                {gmailStatus.lastSyncAt ? ` · Last synced: ${new Date(gmailStatus.lastSyncAt).toLocaleString()}` : ''}
              </div>
            </div>
            <label className="flex items-center gap-2 text-xs text-gray-700 cursor-pointer">
              <input
                type="checkbox"
                checked={Boolean(gmailStatus.autoLogApplications)}
                disabled={updatePrefsMutation.isPending}
                onChange={(e) => updatePrefsMutation.mutate(e.target.checked)}
              />
              Auto-log high-confidence confirmation emails directly (skip Review Queue)
            </label>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={syncGmailMutation.isPending}
                onClick={() => syncGmailMutation.mutate()}
                className="px-3 py-1.5 rounded bg-indigo-600 text-white text-xs font-medium hover:bg-indigo-700 disabled:opacity-50"
              >
                {syncGmailMutation.isPending ? 'Syncing...' : 'Sync Now'}
              </button>
              <button
                type="button"
                disabled={disconnectGmailMutation.isPending}
                onClick={() => disconnectGmailMutation.mutate()}
                className="px-3 py-1.5 rounded border border-red-300 text-red-700 text-xs font-medium hover:bg-red-50"
              >
                Disconnect &amp; Delete All Email Data
              </button>
            </div>
          </div>
        ) : (
          <div className="space-y-2">
            <button
              type="button"
              disabled={connectGmailMutation.isPending}
              onClick={() => connectGmailMutation.mutate()}
              className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
            >
              {connectGmailMutation.isPending ? 'Redirecting...' : 'Connect Gmail'}
            </button>
            {gmailStatus && !gmailStatus.oauthConfigured && (
              <p className="text-xs text-gray-500">
                Set <code className="bg-gray-100 px-1 rounded">GOOGLE_CLIENT_ID</code> and{' '}
                <code className="bg-gray-100 px-1 rounded">GOOGLE_CLIENT_SECRET</code> in the backend environment to enable live Google sign-in.
              </p>
            )}
          </div>
        )}
      </div>

      <div className="bg-white p-5 rounded-lg shadow space-y-4">
        <div>
          <h2 className="text-xl font-bold text-gray-900">Browser Extension (Auto-Log While Applying)</h2>
          <p className="text-xs text-gray-500">
            Load the extension from <code className="bg-gray-100 px-1 rounded">extension/dist</code> in Brave/Chrome (<code className="bg-gray-100 px-1 rounded">brave://extensions</code> → Developer mode → Load unpacked), paste the token below, turn on <strong>Hands-free Auto-Log</strong>, and click <strong>Enable on All Company Career Sites</strong>. Extension tokens only work for <code className="bg-gray-100 px-1 rounded">/api/applications/ingest</code>.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <input
            type="text"
            value={tokenLabel}
            onChange={(e) => setTokenLabel(e.target.value)}
            placeholder="Token label (e.g., Brave Laptop)"
            className="border rounded px-3 py-1.5 text-sm w-60"
          />
          <button
            type="button"
            disabled={createTokenMutation.isPending}
            onClick={() => createTokenMutation.mutate(tokenLabel)}
            className="px-3 py-1.5 rounded bg-indigo-600 text-white text-xs font-medium hover:bg-indigo-700"
          >
            Generate Extension Token
          </button>
        </div>

        {newToken && (
          <div className="bg-indigo-50 border border-indigo-200 rounded p-3 space-y-1">
            <div className="text-xs font-semibold text-indigo-900">
              Copy this token into the CareerDB extension popup now (shown once):
            </div>
            <div className="font-mono text-xs bg-white border rounded p-2 select-all break-all">
              {newToken}
            </div>
          </div>
        )}

        {extTokens && extTokens.length > 0 && (
          <table className="w-full text-sm text-left border-collapse">
            <thead>
              <tr className="border-b text-xs text-gray-500">
                <th className="py-2 pr-3">Label</th>
                <th className="py-2 pr-3">Created</th>
                <th className="py-2 pr-3">Status</th>
                <th className="py-2">Action</th>
              </tr>
            </thead>
            <tbody>
              {extTokens.map((t) => (
                <tr key={t.id} className="border-b last:border-b-0">
                  <td className="py-2 pr-3 font-medium">{t.label}</td>
                  <td className="py-2 pr-3 text-xs text-gray-500">
                    {new Date(t.created_at).toLocaleString()}
                  </td>
                  <td className="py-2 pr-3 text-xs">
                    {t.revoked_at ? (
                      <span className="text-gray-400">Revoked</span>
                    ) : (
                      <span className="text-green-700 font-medium">Active</span>
                    )}
                  </td>
                  <td className="py-2">
                    {!t.revoked_at && (
                      <button
                        type="button"
                        onClick={() => revokeTokenMutation.mutate(t.id)}
                        className="text-xs text-red-600 hover:underline"
                      >
                        Revoke
                      </button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
