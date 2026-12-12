import { useState } from 'react';
import { Navigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient, getStoredToken } from '../api/client';

interface RiskSignal {
  code: string;
  severity: 'LOW' | 'MEDIUM' | 'HIGH';
  title: string;
  detail: string;
  suggestedCheck: string;
  weight: number;
}

interface ListingCheckResult {
  id: string;
  textHash: string;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  riskScore: number;
  modelProbability: number;
  signals: RiskSignal[];
  summaryExplanation: string;
  suggestedChecks: string[];
  modelVersion: string;
}

interface HistoryRow {
  id: string;
  textHash: string;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  riskScore: number;
  modelVersion: string;
  createdAt: string;
  signals: RiskSignal[];
}

const BADGE_STYLES: Record<'LOW' | 'MEDIUM' | 'HIGH', string> = {
  LOW: 'bg-green-100 text-green-800 border-green-200',
  MEDIUM: 'bg-amber-100 text-amber-800 border-amber-200',
  HIGH: 'bg-red-100 text-red-800 border-red-200',
};

export function ListingCheckPage() {
  const token = getStoredToken();
  const queryClient = useQueryClient();

  const [listingText, setListingText] = useState('');
  const [companyName, setCompanyName] = useState('');
  const [contactEmail, setContactEmail] = useState('');
  const [applyUrl, setApplyUrl] = useState('');
  const [result, setResult] = useState<ListingCheckResult | null>(null);

  const { data: history } = useQuery<HistoryRow[]>({
    queryKey: ['listing-history'],
    queryFn: () => apiClient.get<HistoryRow[]>('/listings/history').then((r) => r.data),
    enabled: !!token,
  });

  const checkMutation = useMutation({
    mutationFn: () =>
      apiClient
        .post<ListingCheckResult>('/listings/check', {
          listingText,
          companyName: companyName.trim() || null,
          contactEmail: contactEmail.trim() || null,
          applyUrl: applyUrl.trim() || null,
        })
        .then((r) => r.data),
    onSuccess: (data) => {
      setResult(data);
      void queryClient.invalidateQueries({ queryKey: ['listing-history'] });
    },
  });

  if (!token) {
    return <Navigate to="/login" replace />;
  }

  return (
    <div className="space-y-6">
      <div className="bg-white p-5 rounded-lg shadow space-y-4">
        <div>
          <h2 className="text-xl font-bold text-gray-900">Job Listing Risk Checker</h2>
          <p className="text-xs text-gray-500">
            Paste job description text you are reviewing to inspect common risk signals (upfront fee requests, messaging-only contact, domain mismatches, early ID demands). CareerDB never fetches external job links and stores only a cryptographic hash of the text.
          </p>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            checkMutation.mutate();
          }}
          className="space-y-3"
        >
          <div>
            <label className="block text-xs font-medium text-gray-600 mb-1">
              Job Posting Text
            </label>
            <textarea
              value={listingText}
              onChange={(e) => setListingText(e.target.value)}
              rows={6}
              placeholder="Paste the job posting text, message, or email invitation here..."
              className="w-full border rounded p-2.5 text-sm"
              required
            />
          </div>

          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <div>
              <label className="block text-xs font-medium text-gray-600 mb-1">
                Claimed Company (optional)
              </label>
              <input
                type="text"
                value={companyName}
                onChange={(e) => setCompanyName(e.target.value)}
                placeholder="e.g., Acme Cloud"
                className="w-full border rounded p-2 text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-gray-600 mb-1">
                Recruiter / Contact Email (optional)
              </label>
              <input
                type="text"
                value={contactEmail}
                onChange={(e) => setContactEmail(e.target.value)}
                placeholder="e.g., hr@company.com"
                className="w-full border rounded p-2 text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-gray-600 mb-1">
                Application Link Host (optional)
              </label>
              <input
                type="text"
                value={applyUrl}
                onChange={(e) => setApplyUrl(e.target.value)}
                placeholder="e.g., https://careers.company.com/..."
                className="w-full border rounded p-2 text-sm"
              />
            </div>
          </div>

          <div className="flex justify-end">
            <button
              type="submit"
              disabled={checkMutation.isPending || !listingText.trim()}
              className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
            >
              {checkMutation.isPending ? 'Checking...' : 'Check Risk Signals'}
            </button>
          </div>
        </form>
      </div>

      {result && (
        <div className="bg-white p-5 rounded-lg shadow space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-3">
              <span className={`px-3 py-1 rounded-full text-xs font-bold border ${BADGE_STYLES[result.riskLevel]}`}>
                {result.riskLevel} RISK
              </span>
              <span className="text-sm font-medium text-gray-700">
                Score: {(result.riskScore * 100).toFixed(0)} / 100
              </span>
            </div>
            <span className="text-xs text-gray-400">Model: {result.modelVersion}</span>
          </div>

          <p className="text-sm text-gray-800 leading-relaxed">{result.summaryExplanation}</p>

          {result.signals.length > 0 && (
            <div className="space-y-2">
              <h3 className="text-sm font-semibold text-gray-900">Detected Signals</h3>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                {result.signals.map((s) => (
                  <div key={s.code} className="border rounded p-3 space-y-1">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-sm font-semibold text-gray-900">{s.title}</span>
                      <span className={`text-[10px] font-bold px-2 py-0.5 rounded border ${BADGE_STYLES[s.severity]}`}>
                        {s.severity}
                      </span>
                    </div>
                    <p className="text-xs text-gray-600">{s.detail}</p>
                  </div>
                ))}
              </div>
            </div>
          )}

          <div className="bg-gray-50 border rounded p-3 space-y-1">
            <h4 className="text-xs font-semibold text-gray-700">Suggested Verification Steps</h4>
            <ul className="list-disc list-inside text-xs text-gray-600 space-y-0.5">
              {result.suggestedChecks.map((check, idx) => (
                <li key={idx}>{check}</li>
              ))}
            </ul>
            <p className="text-[11px] text-gray-400 pt-1">
              Note: Signals highlight risk patterns to verify independently — they are not proof of wrongdoing.
            </p>
          </div>
        </div>
      )}

      {history && history.length > 0 && (
        <div className="bg-white p-5 rounded-lg shadow space-y-3 overflow-x-auto">
          <h3 className="text-lg font-semibold text-gray-900">Recent Checks (Hashes &amp; Signals Only)</h3>
          <table className="w-full text-sm text-left border-collapse">
            <thead>
              <tr className="border-b text-xs text-gray-500">
                <th className="py-2 pr-3">Checked</th>
                <th className="py-2 pr-3">Risk Level</th>
                <th className="py-2 pr-3">Score</th>
                <th className="py-2 pr-3">Signals</th>
                <th className="py-2">Text Hash</th>
              </tr>
            </thead>
            <tbody>
              {history.map((h) => (
                <tr key={h.id} className="border-b last:border-b-0">
                  <td className="py-2 pr-3 text-xs text-gray-600">
                    {new Date(h.createdAt).toLocaleString()}
                  </td>
                  <td className="py-2 pr-3">
                    <span className={`text-xs font-semibold px-2 py-0.5 rounded border ${BADGE_STYLES[h.riskLevel]}`}>
                      {h.riskLevel}
                    </span>
                  </td>
                  <td className="py-2 pr-3 text-xs">{(h.riskScore * 100).toFixed(0)} / 100</td>
                  <td className="py-2 pr-3 text-xs text-gray-600">
                    {h.signals.length === 0 ? 'None' : h.signals.map((s) => s.title).join(', ')}
                  </td>
                  <td className="py-2 font-mono text-xs text-gray-400">{h.textHash.slice(0, 12)}...</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
