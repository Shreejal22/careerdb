interface TenureData {
  completed_stints: number;
  mean_days: number;
  median_days: number;
  leavers: number;
  returners: number;
  boomerang_rate: number;
}

export function TenureCard({ data }: { data: TenureData | undefined }) {
  if (!data) return null;

  const medianMonths = Math.round((Number(data.median_days) || 0) / 30);
  const boomerangRate = (Number(data.boomerang_rate) || 0).toFixed(1);

  return (
    <div className="bg-white p-4 rounded-lg shadow flex flex-col gap-2">
      <h2 className="text-lg font-semibold mb-4">Tenure & Boomerang</h2>
      <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
        <div>
          <p className="text-sm text-gray-500">Median Tenure</p>
          <p className="text-xl font-bold">{medianMonths} months</p>
        </div>
        <div>
          <p className="text-sm text-gray-500">Boomerang Rate</p>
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
