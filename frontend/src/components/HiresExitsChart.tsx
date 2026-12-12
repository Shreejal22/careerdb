import { LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, Legend, ResponsiveContainer } from 'recharts';
import type { ReactNode } from 'react';

interface HiresExitsData {
  month: string;
  hires: number | null;
  rehires: number | null;
  exits: number | null;
  suppressed?: boolean;
}

export function HiresExitsChart({ data }: { data: HiresExitsData[] }) {
  const formatXAxis = (val: string | number): string => {
    if (typeof val !== 'string') return '';
    const [year, month] = val.split('-');
    const date = new Date(parseInt(year, 10), parseInt(month, 10) - 1);
    return date.toLocaleDateString('en-US', { month: 'short', year: 'numeric' });
  };

  const formatTooltipLabel = (label: ReactNode): string => {
    if (typeof label !== 'string') return '';
    const [year, month] = label.split('-');
    const date = new Date(parseInt(year, 10), parseInt(month, 10) - 1);
    return date.toLocaleDateString('en-US', { month: 'long', year: 'numeric' });
  };

  return (
      <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200">
        <h2 className="text-lg font-semibold mb-4">Hires vs Exits</h2>
        <ResponsiveContainer width="100%" height={300}>
          <LineChart data={data}>
            <CartesianGrid strokeDasharray="3 3" />
            <XAxis
                dataKey="month"
                tick={{ fontSize: 12 }}
                interval="preserveStartEnd"
                minTickGap={30}
                tickFormatter={formatXAxis}
            />
            <YAxis />
            <Tooltip
                labelFormatter={formatTooltipLabel}
            />
            <Legend />
            <Line type="monotone" dataKey="hires" name="Hires" stroke="#10b981" strokeWidth={2} dot={false} connectNulls={false} />
            <Line type="monotone" dataKey="rehires" name="Rehires" stroke="#3b82f6" strokeWidth={2} dot={false} connectNulls={false} />
            <Line type="monotone" dataKey="exits" name="Exits" stroke="#f97316" strokeWidth={2} dot={false} connectNulls={false} />
          </LineChart>
        </ResponsiveContainer>
      </div>
  );
}