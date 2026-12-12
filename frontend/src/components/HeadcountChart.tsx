import { LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer } from 'recharts';
import type { ReactNode } from 'react';

interface HeadcountData {
    month: string;
    headcount: number | null;
    suppressed?: boolean;
}

export function HeadcountChart({ data }: { data: HeadcountData[] }) {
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

    const formatTooltipValue = (value: number | string | readonly (number | string)[] | undefined): [string, string] => {
        if (value === null || value === undefined) {
            return ['Not enough data', 'Headcount'];
        }
        return [`${value} employees`, 'Headcount'];
    };

    const hasSuppressed = data.some((d) => d.suppressed);

    return (
        <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200">
            <div className="flex justify-between items-center mb-4">
                <h2 className="text-lg font-semibold">Monthly Headcount</h2>
                {hasSuppressed && (
                    <span className="text-xs text-slate-500">Months with fewer than 5 people are hidden for privacy</span>
                )}
            </div>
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
                    <Line type="monotone" dataKey="headcount" stroke="#0d9488" strokeWidth={2} dot={false} connectNulls={false} />
                </LineChart>
            </ResponsiveContainer>
        </div>
    );
}