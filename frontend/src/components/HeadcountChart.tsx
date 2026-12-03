import { LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer } from 'recharts';

interface HeadcountData {
    month: string;
    headcount: number;
}

export function HeadcountChart({ data }: { data: HeadcountData[] }) {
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

    const formatTooltipValue = (value: any) => {
        return [`${value} employees`, 'Headcount'];
    };

    return (
        <div className="bg-white p-4 rounded-lg shadow">
            <h2 className="text-lg font-semibold mb-4">Monthly Headcount</h2>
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
                        formatter={formatTooltipValue}
                    />
                    <Line type="monotone" dataKey="headcount" stroke="#8884d8" strokeWidth={2} dot={false} />
                </LineChart>
            </ResponsiveContainer>
        </div>
    );
}