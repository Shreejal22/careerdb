interface TenureData {
  completed_stints: number | null;
  mean_days: number | null;
  median_days: number | null;
  kaplan_meier_median_days?: number | null;
  sample_size?: number;
  leavers: number | null;
  returners: number | null;
  boomerang_rate: number | null;
  tenure_suppressed?: boolean;
  boomerang_suppressed?: boolean;
}

export function TenureCard({ data }: { data: TenureData | undefined }) {
  if (!data) return null;

  const kmMedianLabel = data.tenure_suppressed
    ? 'Not enough data'
    : data.kaplan_meier_median_days != null
      ? `${Math.round(data.kaplan_meier_median_days / 30)} months`
      : data.median_days != null
        ? `${Math.round(Number(data.median_days) / 30)} months (completed)`
        : 'Not reached';

  const boomerangRateLabel = data.boomerang_suppressed || data.boomerang_rate == null
    ? 'Not enough data'
    : `${Number(data.boomerang_rate).toFixed(1)}%`;

  const sampleSize = data.sample_size ?? data.completed_stints ?? 0;

  return (
      <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200 flex flex-col gap-2">
        <div className="flex justify-between items-center mb-2">
          <h2 className="text-lg font-semibold">How Long People Stay</h2>
          <span className="text-xs text-slate-500">
          Based on {sampleSize} people
        </span>
        </div>

        <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
          <div title="Typical time people stay, including people who still work here">
            <p className="text-sm text-slate-500 border-b border-dashed border-slate-300 inline-block cursor-help">Typical Stay</p>
            <p className="text-xl font-bold">{kmMedianLabel}</p>
          </div>
          <div title="Share of people who left and later returned">
            <p className="text-sm text-slate-500 border-b border-dashed border-slate-300 inline-block cursor-help">Came Back</p>
            <p className="text-xl font-bold">{boomerangRateLabel}</p>
          </div>
          <div>
            <p className="text-sm text-slate-500">People Who Left</p>
            <p className="text-xl font-bold">{data.boomerang_suppressed ? '—' : (data.leavers ?? 0)}</p>
          </div>
          <div>
            <p className="text-sm text-slate-500">People Who Returned</p>
            <p className="text-xl font-bold">{data.boomerang_suppressed ? '—' : (data.returners ?? 0)}</p>
          </div>
        </div>
      </div>
  );
}