import { LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, Legend, ResponsiveContainer } from 'recharts';

interface HiresExitsData {
  month: string;
  hires: number;
  rehires: number;
  exits: number;
}

export function HiresExitsChart({ data }: { data: HiresExitsData[] }) {
  const formatXAxis = (val: any) => {
    if (typeof val !== 'string') return '';
    const [year, month] = val.split('-');
    const date = new Date(parseInt(year), parseInt(month) - 1);
    return date.toLocaleDateString('en-US', { month: 'short', year: 'numeric' });
  };

  const formatTooltipLabel = (label: any) => {
    if (typeof label !== 'string') return '';
    const [year, month] = label.split('-');
    const date = new Date(parseInt(year), parseInt(month) - 1);
    return date.toLocaleDateString('en-US', { month: 'long', year: 'numeric' });
  };

  return (
      <div className="bg-white p-4 rounded-lg shadow">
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
            <Line type="monotone" dataKey="hires" name="Hires" stroke="#82ca9d" strokeWidth={2} dot={false} />
            <Line type="monotone" dataKey="exits" name="Exits" stroke="#ff7300" strokeWidth={2} dot={false} />
          </LineChart>
        </ResponsiveContainer>
      </div>
  );
}