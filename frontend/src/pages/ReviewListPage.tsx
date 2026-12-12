import { useState } from 'react';
import { Navigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient, getStoredToken } from '../api/client';
import { sourceKindLabel, statusLabel } from '../labels';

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
      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-2">
        <h2 className="text-xl font-bold text-slate-900">Needs Your Review</h2>
        <p className="text-xs text-slate-500">
          When CareerDB isn’t sure about an application or email update, it waits here. Fix the company or role if needed, then confirm or dismiss.
        </p>
      </div>

      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-4">
        {isLoading ? (
          <div className="text-sm text-slate-500">Loading...</div>
        ) : !items || items.length === 0 ? (
          <div className="text-sm text-slate-500 py-4">
            Nothing to review. You’re all caught up.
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
                      <span className="text-xs font-semibold px-2 py-0.5 rounded bg-brand-50 text-brand-700">
                        {sourceKindLabel(item.sourceKind)}
                      </span>
                      <span className="text-xs font-medium text-slate-700">
                        Status: <strong>{statusLabel(p.targetStatus ?? 'APPLIED')}</strong>
                      </span>
                      {p.senderDomain && (
                        <span className="text-xs text-slate-500">from {p.senderDomain}</span>
                      )}
                    </div>
                    <span className="text-xs text-slate-400">
                      {p.receivedDate || new Date(item.createdAt).toLocaleDateString()}
                    </span>
                  </div>

                  <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                    <div>
                      <label className="block text-xs font-medium text-slate-600 mb-1">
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
                      <label className="block text-xs font-medium text-slate-600 mb-1">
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
                      className="px-3 py-1.5 rounded border text-xs text-slate-600 hover:bg-slate-50"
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
                      className="px-3 py-1.5 rounded bg-brand-600 text-white text-xs font-medium hover:bg-brand-700 disabled:opacity-50"
                    >
                      Confirm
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
