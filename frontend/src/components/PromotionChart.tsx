import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer } from 'recharts';
import type { ReactNode } from 'react';
import { apiClient } from '../api/client';

interface CurvePoint {
  months: number;
  survivalProbability: number;
  atRisk: number;
}

interface PromotionBenchmark {
  companyId: string;
  fromLevel: number;
  toLevel: number;
  sampleSize: number;
  eventCount: number;
  suppressed: boolean;
  medianDays: number | null;
  medianMonths: number | null;
  q25Months: number | null;
  q75Months: number | null;
  survivalCurve: CurvePoint[];
  caveat: string;
}

export function PromotionChart({ companyId }: { companyId: string }) {
  const [fromLevel, setFromLevel] = useState(1);
  const [toLevel, setToLevel] = useState(3);

  const { data, isLoading, isError } = useQuery<PromotionBenchmark>({
    queryKey: ['promotion', companyId, fromLevel, toLevel],
    queryFn: () =>
      apiClient
        .get<PromotionBenchmark>(
          `/companies/${companyId}/promotion?fromLevel=${fromLevel}&toLevel=${toLevel}`
        )
        .then((res) => res.data),
    enabled: !!companyId && fromLevel < toLevel,
  });

  const formatXAxis = (val: string | number): string => `${val}m`;
  const formatTooltipLabel = (label: ReactNode): string => `Month ${label}`;
  const formatTooltipValue = (
    value: number | string | readonly (number | string)[] | undefined
  ): [string, string] => {
    const num = typeof value === 'number' ? value : Number(value ?? 0);
    return [`${(num * 100).toFixed(1)}% not yet L${toLevel}`, 'Survival S(t)'];
  };

  return (
    <div className="bg-white p-4 rounded-lg shadow space-y-4">
      <div className="flex flex-wrap justify-between items-center gap-3">
        <div>
          <h2 className="text-lg font-semibold">Promotion Speed Benchmark (Kaplan-Meier)</h2>
          <p className="text-xs text-gray-500">
            Time from first Level {fromLevel} stint to reaching Level {toLevel}+ at this company
          </p>
        </div>

        <div className="flex items-center gap-2 text-sm">
          <label className="text-gray-600" htmlFor="promo-from">From</label>
          <select
            id="promo-from"
            value={fromLevel}
            onChange={(e) => {
              const nextFrom = Number(e.target.value);
              setFromLevel(nextFrom);
              if (toLevel <= nextFrom) {
                setToLevel(Math.min(5, nextFrom + 1));
              }
            }}
            className="border rounded px-2 py-1"
          >
            {[1, 2, 3, 4].map((lvl) => (
              <option key={lvl} value={lvl}>Level {lvl}</option>
            ))}
          </select>

          <label className="text-gray-600" htmlFor="promo-to">To</label>
          <select
            id="promo-to"
            value={toLevel}
            onChange={(e) => setToLevel(Number(e.target.value))}
            className="border rounded px-2 py-1"
          >
            {[2, 3, 4, 5]
              .filter((lvl) => lvl > fromLevel)
              .map((lvl) => (
                <option key={lvl} value={lvl}>Level {lvl}</option>
              ))}
          </select>
        </div>
      </div>

      {isLoading ? (
        <div className="text-gray-500 py-8 text-center">Calculating Kaplan-Meier curve...</div>
      ) : isError ? (
        <div className="text-red-600 py-4">Failed to load promotion benchmark.</div>
      ) : data?.suppressed ? (
        <div className="bg-gray-50 border rounded p-4 text-sm text-gray-600">
          Not enough data (sample size {data.sampleSize} &lt; k = 5) to display promotion metrics.
        </div>
      ) : data ? (
        <>
          <div className="grid grid-cols-2 md:grid-cols-4 gap-4 bg-gray-50 p-3 rounded">
            <div>
              <p className="text-xs text-gray-500">Median Time</p>
              <p className="text-lg font-bold">
                {data.medianMonths != null ? `${data.medianMonths} months` : 'Not reached'}
              </p>
            </div>
            <div>
              <p className="text-xs text-gray-500">25th–75th Percentile</p>
              <p className="text-lg font-bold">
                {data.q25Months != null ? `${data.q25Months}m` : '—'} –{' '}
                {data.q75Months != null ? `${data.q75Months}m` : '—'}
              </p>
            </div>
            <div>
              <p className="text-xs text-gray-500">Cohort Sample (N)</p>
              <p className="text-lg font-bold">{data.sampleSize}</p>
            </div>
            <div>
              <p className="text-xs text-gray-500">Promotions Observed</p>
              <p className="text-lg font-bold">{data.eventCount}</p>
            </div>
          </div>

          {data.survivalCurve.length > 0 && (
            <ResponsiveContainer width="100%" height={280}>
              <LineChart data={data.survivalCurve}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="months" tickFormatter={formatXAxis} tick={{ fontSize: 12 }} />
                <YAxis domain={[0, 1]} tickFormatter={(v: number) => `${Math.round(v * 100)}%`} />
                <Tooltip labelFormatter={formatTooltipLabel} formatter={formatTooltipValue} />
                <Line
                  type="stepAfter"
                  dataKey="survivalProbability"
                  stroke="#6366f1"
                  strokeWidth={2}
                  dot={false}
                />
              </LineChart>
            </ResponsiveContainer>
          )}

          <p className="text-xs text-gray-500 italic">{data.caveat}</p>
        </>
      ) : null}
    </div>
  );
}
