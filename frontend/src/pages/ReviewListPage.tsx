import { useState } from 'react';
import { Navigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient, getStoredToken } from '../api/client';

interface ReviewPayload {
  signalType?: string;
  targetStatus?: string;
  companyName?: string;
  roleTitle?: string;
  senderDomain?: string;
  receivedDate?: string;
  confidence?: number;
  candidateCompany?: string;
  candidateRole?: string;
  site?: string;
  url?: string;
}

interface ReviewItem {
  id: string;
  itemType: string;
  sourceKind: string;
  status: string;
  createdAt: string;
  payload: ReviewPayload;
}

export function ReviewListPage() {
  const token = getStoredToken();
  const queryClient = useQueryClient();
  const [companyEdits, setCompanyEdits] = useState<Record<string, string>>({});
  const [roleEdits, setRoleEdits] = useState<Record<string, string>>({});

  const { data: items, isLoading } = useQuery<ReviewItem[]>({
    queryKey: ['review-queue'],
    queryFn: () => apiClient.get<ReviewItem[]>('/applications/review').then((r) => r.data),
    enabled: !!token,
  });

  const resolveMutation = useMutation({
    mutationFn: ({
      id,
      outcome,
      companyName,
      roleName,
    }: {
      id: string;
      outcome: 'APPROVED' | 'REJECTED';
      companyName?: string;
      roleName?: string;
    }) =>
      apiClient.post(`/applications/review/${id}/resolve`, {
        outcome,
        companyName: companyName || undefined,
        roleName: roleName || undefined,
      }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['review-queue'] });
      void queryClient.invalidateQueries({ queryKey: ['applications'] });
      void queryClient.invalidateQueries({ queryKey: ['app-metrics'] });
      void queryClient.invalidateQueries({ queryKey: ['app-funnel'] });
    },
  });

  if (!token) {
    return <Navigate to="/login" replace />;
  }

  return (
    <div className="space-y-6">
      <div className="bg-white p-5 rounded-lg shadow space-y-2">
        <h2 className="text-xl font-bold text-gray-900">Captured Updates Waiting for Review</h2>
        <p className="text-xs text-gray-500">
          When CareerDB detects a hiring email or extension capture that is uncertain or does not match an existing application cleanly, it waits here until you confirm or dismiss it. Raw email bodies are never stored.
        </p>
      </div>

      <div className="bg-white p-5 rounded-lg shadow space-y-4">
        {isLoading ? (
          <div className="text-sm text-gray-500">Loading review queue...</div>
        ) : !items || items.length === 0 ? (
          <div className="text-sm text-gray-500 py-4">
            No pending items right now. Connect Gmail or use the browser extension in Settings to capture updates automatically.
          </div>
        ) : (
          <div className="space-y-4">
            {items.map((item) => {
              const p = item.payload ?? {};
              const companyVal = companyEdits[item.id] ?? p.companyName ?? p.candidateCompany ?? '';
              const roleVal = roleEdits[item.id] ?? p.roleTitle ?? p.candidateRole ?? '';

              return (
                <div key={item.id} className="border rounded-lg p-4 space-y-3">
                  <div className="flex flex-wrap justify-between items-center gap-2">
                    <div className="flex items-center gap-2">
                      <span className="text-xs font-semibold px-2 py-0.5 rounded bg-indigo-50 text-indigo-700">
                        {item.sourceKind}
                      </span>
                      <span className="text-xs font-medium text-gray-700">
                        Detected status: <strong>{p.targetStatus ?? 'APPLIED'}</strong>
                      </span>
                      {p.senderDomain && (
                        <span className="text-xs text-gray-500">from {p.senderDomain}</span>
                      )}
                    </div>
                    <span className="text-xs text-gray-400">
                      {p.receivedDate || new Date(item.createdAt).toLocaleDateString()}
                    </span>
                  </div>

                  <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                    <div>
                      <label className="block text-xs font-medium text-gray-600 mb-1">
                        Company Name
                      </label>
                      <input
                        type="text"
                        value={companyVal}
                        onChange={(e) =>
                          setCompanyEdits((prev) => ({ ...prev, [item.id]: e.target.value }))
                        }
                        placeholder="Enter company name"
                        className="w-full border rounded p-2 text-sm"
                      />
                    </div>
                    <div>
                      <label className="block text-xs font-medium text-gray-600 mb-1">
                        Role Title
                      </label>
                      <input
                        type="text"
                        value={roleVal}
                        onChange={(e) =>
                          setRoleEdits((prev) => ({ ...prev, [item.id]: e.target.value }))
                        }
                        placeholder="Enter role title"
                        className="w-full border rounded p-2 text-sm"
                      />
                    </div>
                  </div>

                  <div className="flex justify-end gap-2">
                    <button
                      type="button"
                      disabled={resolveMutation.isPending}
                      onClick={() =>
                        resolveMutation.mutate({ id: item.id, outcome: 'REJECTED' })
                      }
                      className="px-3 py-1.5 rounded border text-xs text-gray-600 hover:bg-gray-50"
                    >
                      Dismiss
                    </button>
                    <button
                      type="button"
                      disabled={resolveMutation.isPending}
                      onClick={() =>
                        resolveMutation.mutate({
                          id: item.id,
                          outcome: 'APPROVED',
                          companyName: companyVal.trim(),
                          roleName: roleVal.trim(),
                        })
                      }
                      className="px-3 py-1.5 rounded bg-indigo-600 text-white text-xs font-medium hover:bg-indigo-700 disabled:opacity-50"
                    >
                      Confirm &amp; Apply
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
