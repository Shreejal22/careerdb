import { LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, Legend, ResponsiveContainer } from 'recharts';

interface HiresExitsData {
  month_start: string;
  hires: number;
  rehires: number;
  exits: number;
}

export function HiresExitsChart({ data }: { data: HiresExitsData[] }) {
  return (
    <div className="bg-white p-4 rounded-lg shadow">
      <h2 className="text-lg font-semibold mb-4">Hires vs Exits</h2>
      <ResponsiveContainer width="100%" height={300}>
        <LineChart data={data}>
          <CartesianGrid strokeDasharray="3 3" />
          <XAxis dataKey="month_start" tick={{ fontSize: 12 }} />
          <YAxis />
          <Tooltip />
          <Legend />
          <Line type="monotone" dataKey="hires" name="Hires" stroke="#82ca9d" strokeWidth={2} dot={false} />
          <Line type="monotone" dataKey="exits" name="Exits" stroke="#ff7300" strokeWidth={2} dot={false} />
        </LineChart>
      </ResponsiveContainer>
    </div>
  );
}
