import { useState } from 'react';
import { Navigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  BarChart,
  Bar,
  LineChart,
  Line,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  ResponsiveContainer,
} from 'recharts';
import type { ReactNode } from 'react';
import axios from 'axios';
import { apiClient, getStoredToken } from '../api/client';
import { humanize, statusLabel } from '../labels';

interface JobSource {
  id: string;
  name: string;
  category: string;
  base_url: string;
}

interface ClickPrompt {
  id: string;
  source_id: string;
  source_name: string;
  base_url: string;
  clicked_at: string;
}

interface ResumeVersion {
  id: string;
  label: string;
}

interface CompanyOption {
  id: string;
  canonicalName: string;
  industry: string | null;
  synthetic?: boolean;
}

interface RoleOption {
  id: string;
  name: string;
  family: string;
  level: number;
}

interface ApplicationRow {
  id: string;
  applied_date: string;
  status: string;
  notes: string | null;
  company_category: string;
  share_opt_in: boolean;
  company_id: string;
  company_name: string;
  role_id: string;
  role_name: string;
  source_id: string;
  source_name: string;
  resume_version_id: string | null;
  resume_version: string | null;
}

interface GroupMetric {
  sourceName: string;
  totalApplications: number;
  eligibleApplications: number;
  responses: number;
  responseRate: number;
  wilsonLower: number;
  wilsonUpper: number;
  notEnoughData: boolean;
}

interface FunnelData {
  applied: number;
  replied: number;
  interviewing: number;
  offered: number;
}

interface ResponseTimeSummary {
  sampleSize: number;
  eventCount: number;
  medianDays: number | null;
  curve: Array<{ days: number; survivalProbability: number }>;
}

const STATUS_OPTIONS = [
  'APPLIED',
  'ACKNOWLEDGED',
  'REPLIED',
  'INTERVIEWING',
  'OFFERED',
  'REJECTED',
  'NO_RESPONSE',
];

const CATEGORY_OPTIONS = [
  'AI',
  'PRODUCT',
  'IT_SERVICES',
  'FINTECH',
  'ECOMMERCE',
  'CONSULTING',
  'HARDWARE',
  'OTHER',
];

export function ApplicationsPage() {
  const token = getStoredToken();
  const queryClient = useQueryClient();

  const [companyName, setCompanyName] = useState('');
  const [roleName, setRoleName] = useState('');
  const [sourceId, setSourceId] = useState('');
  const [resumeVersionId, setResumeVersionId] = useState('');
  const [companyCategory, setCompanyCategory] = useState('PRODUCT');
  const [appliedDate, setAppliedDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [notes, setNotes] = useState('');
  const [shareOptIn, setShareOptIn] = useState(false);
  const [pendingClickId, setPendingClickId] = useState<string | null>(null);
  const [newResumeLabel, setNewResumeLabel] = useState('');
  const [groupBy, setGroupBy] = useState<'site' | 'category' | 'resume'>('site');
  const [formError, setFormError] = useState<string | null>(null);

  const {
    data: sources,
    isLoading: loadingSources,
    isError: sourcesError,
  } = useQuery<JobSource[]>({
    queryKey: ['sources'],
    queryFn: () => apiClient.get<JobSource[]>('/sources').then((r) => r.data),
    enabled: !!token,
  });

  const { data: clickPrompts } = useQuery<ClickPrompt[]>({
    queryKey: ['click-prompts'],
    queryFn: () => apiClient.get<ClickPrompt[]>('/applications/click-prompts').then((r) => r.data),
    enabled: !!token,
  });

  const { data: resumes } = useQuery<ResumeVersion[]>({
    queryKey: ['resume-versions'],
    queryFn: () => apiClient.get<ResumeVersion[]>('/resume-versions').then((r) => r.data),
    enabled: !!token,
  });

  const { data: companies } = useQuery<CompanyOption[]>({
    queryKey: ['all-companies'],
    queryFn: () => apiClient.get<CompanyOption[]>('/companies').then((r) => r.data),
    enabled: !!token,
  });

  const { data: roles } = useQuery<RoleOption[]>({
    queryKey: ['roles'],
    queryFn: () => apiClient.get<RoleOption[]>('/roles').then((r) => r.data),
    enabled: !!token,
  });

  const { data: applications, isLoading: loadingApps } = useQuery<ApplicationRow[]>({
    queryKey: ['applications'],
    queryFn: () => apiClient.get<ApplicationRow[]>('/applications').then((r) => r.data),
    enabled: !!token,
  });

  const { data: groupedMetrics } = useQuery<GroupMetric[]>({
    queryKey: ['app-metrics', groupBy],
    queryFn: () =>
      apiClient.get<GroupMetric[]>(`/applications/metrics?groupBy=${groupBy}`).then((r) => r.data),
    enabled: !!token,
  });

  const { data: funnel } = useQuery<FunnelData>({
    queryKey: ['app-funnel'],
    queryFn: () => apiClient.get<FunnelData>('/applications/metrics/funnel').then((r) => r.data),
    enabled: !!token,
  });

  const { data: responseTime } = useQuery<ResponseTimeSummary>({
    queryKey: ['app-response-time'],
    queryFn: () =>
      apiClient.get<ResponseTimeSummary>('/applications/metrics/response-time').then((r) => r.data),
    enabled: !!token,
  });

  const invalidateAll = () => {
    void queryClient.invalidateQueries({ queryKey: ['applications'] });
    void queryClient.invalidateQueries({ queryKey: ['click-prompts'] });
    void queryClient.invalidateQueries({ queryKey: ['all-companies'] });
    void queryClient.invalidateQueries({ queryKey: ['roles'] });
    void queryClient.invalidateQueries({ queryKey: ['app-metrics'] });
    void queryClient.invalidateQueries({ queryKey: ['app-funnel'] });
    void queryClient.invalidateQueries({ queryKey: ['app-response-time'] });
  };

  const createAppMutation = useMutation({
    mutationFn: async () => {
      const effectiveSource = sourceId || (sources?.[0]?.id ?? '');
      const res = await apiClient.post<{ id: string }>('/applications', {
        companyName: companyName.trim(),
        roleName: roleName.trim(),
        sourceId: effectiveSource,
        resumeVersionId: resumeVersionId || null,
        appliedDate,
        notes: notes.trim() || null,
        companyCategory,
        shareOptIn,
      });
      if (pendingClickId) {
        await apiClient.post(`/applications/click-prompts/${pendingClickId}/resolve`, {
          outcome: 'APPLIED',
          applicationId: res.data.id,
        });
      }
      return res.data;
    },
    onSuccess: () => {
      setCompanyName('');
      setRoleName('');
      setNotes('');
      setPendingClickId(null);
      setFormError(null);
      invalidateAll();
    },
    onError: (err) => {
      if (axios.isAxiosError(err)) {
        const msg = (err.response?.data as { message?: string; detail?: string } | undefined);
        setFormError(msg?.message || msg?.detail || 'Failed to log application.');
      } else {
        setFormError('Failed to log application.');
      }
    },
  });

  const updateStatusMutation = useMutation({
    mutationFn: ({ appId, status }: { appId: string; status: string }) =>
      apiClient.patch(`/applications/${appId}/status`, { status }),
    onSuccess: invalidateAll,
  });

  const deleteAppMutation = useMutation({
    mutationFn: (appId: string) => apiClient.delete(`/applications/${appId}`),
    onSuccess: invalidateAll,
  });

  const resolveClickMutation = useMutation({
    mutationFn: ({ clickId, outcome }: { clickId: string; outcome: string }) =>
      apiClient.post(`/applications/click-prompts/${clickId}/resolve`, { outcome }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['click-prompts'] });
    },
  });

  const createResumeMutation = useMutation({
    mutationFn: (label: string) => apiClient.post<ResumeVersion>('/resume-versions', { label }),
    onSuccess: (res) => {
      setNewResumeLabel('');
      setResumeVersionId(res.data.id);
      void queryClient.invalidateQueries({ queryKey: ['resume-versions'] });
    },
  });

  if (!token) {
    return <Navigate to="/login" replace />;
  }

  const handleOpenSource = async (src: JobSource) => {
    try {
      await apiClient.post(`/sources/${src.id}/click`);
      void queryClient.invalidateQueries({ queryKey: ['click-prompts'] });
    } finally {
      window.open(src.base_url, '_blank', 'noopener,noreferrer');
    }
  };

  const activeSource = sourceId || (sources?.[0]?.id ?? '');
  const externalBoards = sources?.filter((src) => src.category !== 'DIRECT') ?? [];
  const realCompanySuggestions = companies?.filter((c) => !c.synthetic) ?? [];

  const funnelChartData = funnel
    ? [
        { stage: 'Applied', count: funnel.applied },
        { stage: 'Replied', count: funnel.replied },
        { stage: 'Interviewing', count: funnel.interviewing },
        { stage: 'Offered', count: funnel.offered },
      ]
    : [];

  return (
    <div className="space-y-6">
      {/* Unresolved Click Prompts */}
      {clickPrompts && clickPrompts.length > 0 && (
        <div className="bg-brand-50 border border-brand-200 rounded-lg p-4 space-y-2">
          <h3 className="text-sm font-semibold text-brand-900">
            Did you apply after visiting these sites?
          </h3>
          <div className="space-y-2">
            {clickPrompts.map((cp) => (
              <div
                key={cp.id}
                className="flex flex-wrap items-center justify-between gap-2 bg-white p-2.5 rounded border text-sm"
              >
                <span>
                  Visited <strong>{cp.source_name}</strong> ({new Date(cp.clicked_at).toLocaleString()})
                </span>
                <div className="flex gap-2">
                  <button
                    type="button"
                    onClick={() => {
                      setSourceId(cp.source_id);
                      setPendingClickId(cp.id);
                    }}
                    className="px-2.5 py-1 rounded bg-brand-600 text-white text-xs font-medium"
                  >
                    Yes, log it
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      resolveClickMutation.mutate({ clickId: cp.id, outcome: 'NOT_APPLIED' })
                    }
                    className="px-2.5 py-1 rounded bg-slate-100 text-slate-700 text-xs"
                  >
                    Did not apply
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      resolveClickMutation.mutate({ clickId: cp.id, outcome: 'DISMISSED' })
                    }
                    className="px-2.5 py-1 rounded text-slate-500 text-xs hover:bg-slate-100"
                  >
                    Dismiss
                  </button>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Job-Site Directory (Links Only) */}
      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-3">
        <div>
          <h2 className="text-xl font-bold text-slate-900">Find &amp; Apply on External Job Sites</h2>
          <p className="text-xs text-slate-500">
            Open an external job board to apply (CareerDB hosts no job postings). Clicking only notes that you visited the site — it never logs an application unless you confirm it below.
          </p>
        </div>
        {sourcesError ? (
          <div className="bg-amber-50 border border-amber-200 text-amber-800 p-3 rounded text-xs">
            Could not load job sites. Please try again in a moment.
          </div>
        ) : loadingSources ? (
          <div className="text-xs text-slate-500">Loading job boards...</div>
        ) : externalBoards.length === 0 ? (
          <div className="text-xs text-slate-500">No external job boards configured.</div>
        ) : (
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            {externalBoards.map((src) => (
              <button
                key={src.id}
                type="button"
                onClick={() => void handleOpenSource(src)}
                className="border rounded-lg p-3 text-left hover:border-brand-400 hover:bg-brand-50/40 transition"
              >
                <div className="font-semibold text-slate-900 text-sm">{src.name}</div>
                <div className="text-xs text-slate-500">{humanize(src.category)}</div>
                <div className="text-xs text-brand-600 mt-1">Open site →</div>
              </button>
            ))}
          </div>
        )}
      </div>

      {/* Quick Log Application Form */}
      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-4">
        <div className="flex flex-wrap justify-between items-start gap-3">
          <div>
            <h3 className="text-lg font-semibold text-slate-900">
              Log Application
            </h3>
            <p className="text-xs text-slate-500">
              Type any company and role you applied to. Save resume labels on the right to compare which resume gets more replies.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <input
              type="text"
              value={newResumeLabel}
              onChange={(e) => setNewResumeLabel(e.target.value)}
              placeholder="Save resume label (e.g., Backend CV v2)"
              className="border rounded px-2 py-1 text-xs w-56"
            />
            <button
              type="button"
              disabled={!newResumeLabel.trim() || createResumeMutation.isPending}
              onClick={() => createResumeMutation.mutate(newResumeLabel.trim())}
              className="bg-slate-100 hover:bg-slate-200 text-slate-800 px-2.5 py-1 rounded text-xs font-medium disabled:opacity-50"
            >
              + Add Resume
            </button>
          </div>
        </div>

        {formError && (
          <div className="bg-red-50 border border-red-200 text-red-700 p-3 rounded text-sm">
            {formError}
          </div>
        )}

        <form
          onSubmit={(e) => {
            e.preventDefault();
            createAppMutation.mutate();
          }}
          className="grid grid-cols-1 md:grid-cols-3 gap-3"
        >
          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">Company Name</label>
            <input
              type="text"
              list="company-suggestions"
              value={companyName}
              onChange={(e) => setCompanyName(e.target.value)}
              placeholder="e.g., Google, Razorpay, Zepto..."
              className="w-full border rounded p-2 text-sm"
              required
            />
            <datalist id="company-suggestions">
              {realCompanySuggestions.map((c) => (
                <option key={c.id} value={c.canonicalName} />
              ))}
            </datalist>
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">Role Title</label>
            <input
              type="text"
              list="role-suggestions"
              value={roleName}
              onChange={(e) => setRoleName(e.target.value)}
              placeholder="e.g., Backend Engineer, Data Analyst..."
              className="w-full border rounded p-2 text-sm"
              required
            />
            <datalist id="role-suggestions">
              {roles?.map((r) => (
                <option key={r.id} value={r.name} />
              ))}
            </datalist>
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">
              Where Did You Apply?
            </label>
            <select
              value={activeSource}
              onChange={(e) => setSourceId(e.target.value)}
              className="w-full border rounded p-2 text-sm"
            >
              {sources?.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.category === 'DIRECT' ? 'Direct (Company Website)' : s.name}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">
              Company Type
            </label>
            <select
              value={companyCategory}
              onChange={(e) => setCompanyCategory(e.target.value)}
              className="w-full border rounded p-2 text-sm"
            >
              {CATEGORY_OPTIONS.map((cat) => (
                <option key={cat} value={cat}>
                  {humanize(cat)}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">
              Resume Version Used (optional)
            </label>
            <select
              value={resumeVersionId}
              onChange={(e) => setResumeVersionId(e.target.value)}
              className="w-full border rounded p-2 text-sm"
            >
              <option value="">Not specified</option>
              {resumes?.map((rv) => (
                <option key={rv.id} value={rv.id}>
                  {rv.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">Applied Date</label>
            <input
              type="date"
              value={appliedDate}
              onChange={(e) => setAppliedDate(e.target.value)}
              className="w-full border rounded p-2 text-sm"
              required
            />
          </div>

          <div className="md:col-span-2">
            <label className="block text-xs font-medium text-slate-600 mb-1">Notes</label>
            <input
              type="text"
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              placeholder="Referral, team, or role notes..."
              className="w-full border rounded p-2 text-sm"
            />
          </div>

          <div className="flex items-end justify-between gap-2">
            <label className="flex items-center gap-2 text-xs text-slate-600">
              <input
                type="checkbox"
                checked={shareOptIn}
                onChange={(e) => setShareOptIn(e.target.checked)}
              />
              Share anonymously for company reply stats
            </label>
            <button
              type="submit"
              disabled={
                createAppMutation.isPending ||
                !companyName.trim() ||
                !roleName.trim() ||
                !activeSource
              }
              className="bg-brand-600 text-white px-4 py-2 rounded text-sm font-medium disabled:opacity-50"
            >
              {createAppMutation.isPending ? 'Saving...' : 'Log Application'}
            </button>
          </div>
        </form>
      </div>

      {/* Applications Table */}
      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-3 overflow-x-auto">
        <h3 className="text-lg font-semibold text-slate-900">My Applications</h3>
        {loadingApps ? (
          <div className="text-sm text-slate-500">Loading applications...</div>
        ) : !applications || applications.length === 0 ? (
          <div className="text-sm text-slate-500 py-4">No applications logged yet.</div>
        ) : (
          <table className="w-full text-sm text-left border-collapse">
            <thead>
              <tr className="border-b text-xs text-slate-500">
                <th className="py-2 pr-3">Date</th>
                <th className="py-2 pr-3">Company</th>
                <th className="py-2 pr-3">Role</th>
                <th className="py-2 pr-3">Source</th>
                <th className="py-2 pr-3">Category</th>
                <th className="py-2 pr-3">Resume</th>
                <th className="py-2 pr-3">Status</th>
                <th className="py-2">Actions</th>
              </tr>
            </thead>
            <tbody>
              {applications.map((app) => (
                <tr key={app.id} className="border-b last:border-b-0">
                  <td className="py-2 pr-3 font-mono text-xs">{app.applied_date}</td>
                  <td className="py-2 pr-3 font-medium">{app.company_name}</td>
                  <td className="py-2 pr-3">{app.role_name}</td>
                  <td className="py-2 pr-3">{app.source_name}</td>
                  <td className="py-2 pr-3 text-xs text-slate-600">{humanize(app.company_category)}</td>
                  <td className="py-2 pr-3 text-xs text-slate-600">{app.resume_version ?? '—'}</td>
                  <td className="py-2 pr-3">
                    <select
                      value={app.status}
                      onChange={(e) =>
                        updateStatusMutation.mutate({ appId: app.id, status: e.target.value })
                      }
                      className="border rounded px-2 py-1 text-xs"
                    >
                      {STATUS_OPTIONS.map((st) => (
                        <option key={st} value={st}>
                          {statusLabel(st)}
                        </option>
                      ))}
                    </select>
                  </td>
                  <td className="py-2">
                    <button
                      type="button"
                      onClick={() => deleteAppMutation.mutate(app.id)}
                      className="text-xs text-red-600 hover:underline"
                    >
                      Delete
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {/* Response Metrics */}
      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-4">
        <div className="flex flex-wrap justify-between items-center gap-3">
          <div>
            <h3 className="text-lg font-semibold text-slate-900">
              Your Reply &amp; Interview Rates
            </h3>
            <p className="text-xs text-slate-500">
              Measured on applications at least 30 days old. Automatic &ldquo;application received&rdquo; emails are not counted as replies.
            </p>
          </div>
          <div className="flex gap-1">
            {(['site', 'category', 'resume'] as const).map((g) => (
              <button
                key={g}
                type="button"
                onClick={() => setGroupBy(g)}
                className={`px-3 py-1 rounded text-xs font-medium capitalize ${
                  groupBy === g ? 'bg-brand-600 text-white' : 'bg-slate-100 text-slate-700'
                }`}
              >
                By {g}
              </button>
            ))}
          </div>
        </div>

        {!groupedMetrics || groupedMetrics.length === 0 ? (
          <div className="text-sm text-slate-500">Log applications to see your reply rates.</div>
        ) : (
          <table className="w-full text-sm text-left border-collapse">
            <thead>
              <tr className="border-b text-xs text-slate-500">
                <th className="py-2 pr-3">Group</th>
                <th className="py-2 pr-3">Total Logged</th>
                <th className="py-2 pr-3">30+ Days Old</th>
                <th className="py-2 pr-3">Replies</th>
                <th className="py-2 pr-3">Reply Rate</th>
              </tr>
            </thead>
            <tbody>
              {groupedMetrics.map((m) => (
                <tr key={m.sourceName} className="border-b last:border-b-0">
                  <td className="py-2 pr-3 font-medium">{m.sourceName}</td>
                  <td className="py-2 pr-3">{m.totalApplications}</td>
                  <td className="py-2 pr-3">{m.eligibleApplications}</td>
                  <td className="py-2 pr-3">{m.responses}</td>
                  <td className="py-2 pr-3">
                    {m.eligibleApplications === 0 ? (
                      <span className="text-xs text-slate-500">Waiting for applications to reach 30 days</span>
                    ) : (
                      <span>
                        <strong>{m.responseRate}%</strong>{' '}
                        <span className="text-xs text-slate-500">
                          (likely {m.wilsonLower}% – {m.wilsonUpper}%)
                        </span>
                        {m.notEnoughData && (
                          <span className="ml-2 text-xs bg-amber-100 text-amber-800 px-1.5 py-0.5 rounded">
                            few applications yet
                          </span>
                        )}
                      </span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}

        <div className="grid grid-cols-1 md:grid-cols-2 gap-6 pt-2">
          <div className="border rounded p-4">
            <h4 className="text-sm font-semibold mb-2">Application Stages</h4>
            <ResponsiveContainer width="100%" height={220}>
              <BarChart data={funnelChartData}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="stage" tick={{ fontSize: 12 }} />
                <YAxis allowDecimals={false} />
                <Tooltip />
                <Bar dataKey="count" fill="#0d9488" radius={[4, 4, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>

          <div className="border rounded p-4">
            <div className="flex justify-between items-center mb-2">
              <h4 className="text-sm font-semibold">How Long Companies Take to Reply</h4>
              <span className="text-xs text-slate-500">
                Typical wait: {responseTime?.medianDays != null ? `${responseTime.medianDays} days` : 'Not enough replies yet'}
              </span>
            </div>
            {responseTime && responseTime.curve.length > 0 ? (
              <ResponsiveContainer width="100%" height={220}>
                <LineChart data={responseTime.curve}>
                  <CartesianGrid strokeDasharray="3 3" />
                  <XAxis dataKey="days" tickFormatter={(v: string | number) => `${v}d`} />
                  <YAxis domain={[0, 1]} tickFormatter={(v: number) => `${Math.round(v * 100)}%`} />
                  <Tooltip
                    labelFormatter={(label: ReactNode) => `Day ${label}`}
                    formatter={(val: number | string | readonly (number | string)[] | undefined) => [
                      `${(Number(val ?? 0) * 100).toFixed(1)}% still waiting for a reply`,
                      'Share still waiting',
                    ]}
                  />
                  <Line type="stepAfter" dataKey="survivalProbability" stroke="#0ea5e9" strokeWidth={2} dot={false} />
                </LineChart>
              </ResponsiveContainer>
            ) : (
              <div className="h-[220px] flex items-center justify-center text-xs text-slate-500">
                Log applications to see reply timing trends.
              </div>
            )}
          </div>
        </div>

        <div className="bg-slate-50 border rounded p-3 text-xs text-slate-600 space-y-1">
          <p className="font-semibold text-slate-700">Things to keep in mind</p>
          <ul className="list-disc list-inside space-y-0.5">
            <li>Rates only reflect the applications you log here, so they may not represent every job you applied to elsewhere.</li>
            <li>Different job sites and company types list different roles and seniority levels, so treat rate differences as hints rather than proof.</li>
            <li>When a group has fewer than 30 older applications, its reply rate has a wider range and is flagged as a small sample.</li>
          </ul>
        </div>
      </div>
    </div>
  );
}
