interface TenureData {
  completed_stints: number;
  mean_days: number;
  median_days: number;
  kaplan_meier_median_days?: number;
  sample_size?: number;
  leavers: number;
  returners: number;
  boomerang_rate: number;
}

export function TenureCard({ data }: { data: TenureData | undefined }) {
  if (!data) return null;

  const kmMedianMonths = data.kaplan_meier_median_days
      ? Math.round(data.kaplan_meier_median_days / 30)
      : Math.round((Number(data.median_days) || 0) / 30);

  const boomerangRate = (Number(data.boomerang_rate) || 0).toFixed(1);
  const sampleSize = data.sample_size ?? data.completed_stints ?? 0;

  return (
      <div className="bg-white p-4 rounded-lg shadow flex flex-col gap-2">
        <div className="flex justify-between items-center mb-2">
          <h2 className="text-lg font-semibold">Tenure & Boomerang</h2>
          <span className="text-xs text-gray-500" title="Sample size for Kaplan-Meier calculation">
          N = {sampleSize} stints
        </span>
        </div>

        <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
          <div title="Kaplan-Meier median tenure, accounting for people still employed">
            <p className="text-sm text-gray-500 border-b border-dashed border-gray-300 inline-block cursor-help">Median Tenure</p>
            <p className="text-xl font-bold">{kmMedianMonths} months</p>
          </div>
          <div title="Share of people who left and later returned">
            <p className="text-sm text-gray-500 border-b border-dashed border-gray-300 inline-block cursor-help">Boomerang Rate</p>
            <p className="text-xl font-bold">{boomerangRate}%</p>
          </div>
          <div>
            <p className="text-sm text-gray-500">Total Leavers</p>
            <p className="text-xl font-bold">{data.leavers ?? 0}</p>
          </div>
          <div>
            <p className="text-sm text-gray-500">Returners</p>
            <p className="text-xl font-bold">{data.returners ?? 0}</p>
          </div>
        </div>
      </div>
  );
}