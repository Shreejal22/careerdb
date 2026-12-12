import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiClient } from '../api/client';

interface CompanyOption {
  id: string;
  canonicalName: string;
  industry: string | null;
}

interface CompanySnapshot {
  companyId: string;
  canonicalName: string;
  industry: string | null;
  latestHeadcount: number | null;
  headcountSuppressed: boolean;
  tenureAndBoomerang: {
    kaplan_meier_median_days: number | null;
    boomerang_rate: number | null;
    tenure_suppressed?: boolean;
    boomerang_suppressed?: boolean;
  };
  promotionBenchmark: {
    medianMonths: number | string;
    sampleSize: number;
    suppressed: boolean;
  };
  topAlumni: Array<{ destination_name: string; transitions: number }>;
}

interface CompareResponse {
  companyA: CompanySnapshot;
  companyB: CompanySnapshot;
}

export function ComparePage() {
  const [companyA, setCompanyA] = useState('');
  const [companyB, setCompanyB] = useState('');

  const { data: companies } = useQuery<CompanyOption[]>({
    queryKey: ['all-companies'],
    queryFn: () => apiClient.get<CompanyOption[]>('/companies').then((res) => res.data),
  });

  const effectiveA = companyA || (companies && companies.length > 1 ? companies[0].id : '');
  const effectiveB = companyB || (companies && companies.length > 1 ? companies[1].id : '');

  const { data: comparison, isLoading, isError } = useQuery<CompareResponse>({
    queryKey: ['compare', effectiveA, effectiveB],
    queryFn: () =>
      apiClient
        .get<CompareResponse>(`/compare?a=${effectiveA}&b=${effectiveB}`)
        .then((res) => res.data),
    enabled: !!effectiveA && !!effectiveB && effectiveA !== effectiveB,
  });

  const renderCard = (snap: CompanySnapshot) => {
    const kmMonths =
      snap.tenureAndBoomerang.kaplan_meier_median_days != null
        ? `${Math.round(snap.tenureAndBoomerang.kaplan_meier_median_days / 30)} months`
        : snap.tenureAndBoomerang.tenure_suppressed
          ? 'Not enough data'
          : 'Not reached';
    const boomerang =
      snap.tenureAndBoomerang.boomerang_rate != null
        ? `${Number(snap.tenureAndBoomerang.boomerang_rate).toFixed(1)}%`
        : 'Not enough data';

    return (
      <div className="bg-white p-5 rounded-xl shadow-sm border border-slate-200 space-y-4">
        <div>
          <h3 className="text-xl font-bold text-slate-900">{snap.canonicalName}</h3>
          <p className="text-sm text-slate-500">{snap.industry}</p>
        </div>
        <div className="grid grid-cols-2 gap-3 text-sm">
          <div className="bg-slate-50 p-3 rounded">
            <p className="text-xs text-slate-500">Latest Headcount</p>
            <p className="font-bold text-lg">
              {snap.headcountSuppressed || snap.latestHeadcount == null ? 'Not enough data' : snap.latestHeadcount}
            </p>
          </div>
          <div className="bg-slate-50 p-3 rounded">
            <p className="text-xs text-slate-500">Typical Time at Company</p>
            <p className="font-bold text-lg">{kmMonths}</p>
          </div>
          <div className="bg-slate-50 p-3 rounded">
            <p className="text-xs text-slate-500">Came Back After Leaving</p>
            <p className="font-bold text-lg">{boomerang}</p>
          </div>
          <div className="bg-slate-50 p-3 rounded">
            <p className="text-xs text-slate-500">Typical Time to Promotion</p>
            <p className="font-bold text-lg">
              {snap.promotionBenchmark.suppressed
                ? 'Not enough data'
                : `${snap.promotionBenchmark.medianMonths} mo`}
            </p>
          </div>
        </div>
        <div>
          <p className="text-xs font-semibold text-slate-600 mb-1">Where People Go Next</p>
          {snap.topAlumni.length === 0 ? (
            <p className="text-xs text-slate-400">Not enough data yet.</p>
          ) : (
            <ul className="text-sm space-y-1">
              {snap.topAlumni.map((a) => (
                <li key={a.destination_name} className="flex justify-between">
                  <span>{a.destination_name}</span>
                  <span className="text-slate-500">{a.transitions}</span>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    );
  };

  return (
    <div className="space-y-6">
      <div className="bg-white p-6 rounded-xl shadow-sm border border-slate-200 space-y-4">
        <h2 className="text-2xl font-bold text-slate-900">Compare Companies</h2>
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <select
            value={effectiveA}
            onChange={(e) => setCompanyA(e.target.value)}
            className="border rounded p-2"
            aria-label="Company A"
          >
            {companies?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.canonicalName} ({c.industry})
              </option>
            ))}
          </select>
          <select
            value={effectiveB}
            onChange={(e) => setCompanyB(e.target.value)}
            className="border rounded p-2"
            aria-label="Company B"
          >
            {companies?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.canonicalName} ({c.industry})
              </option>
            ))}
          </select>
        </div>
      </div>

      {effectiveA === effectiveB ? (
        <div className="bg-yellow-50 border border-yellow-200 text-yellow-800 p-4 rounded">
          Select two different companies to compare side by side.
        </div>
      ) : isLoading ? (
        <div className="text-slate-500">Loading comparison...</div>
      ) : isError ? (
        <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded">
          Failed to load comparison.
        </div>
      ) : comparison ? (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
          {renderCard(comparison.companyA)}
          {renderCard(comparison.companyB)}
        </div>
      ) : null}
    </div>
  );
}
