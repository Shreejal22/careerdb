import { Sankey, Tooltip, ResponsiveContainer } from 'recharts';
import { useState, useEffect } from 'react';

interface AlumniFlowData {
  destination_name: string;
  transitions: number;
}

export function AlumniFlowChart({ data }: { data: AlumniFlowData[] }) {
  const [sankeyData, setSankeyData] = useState<{ nodes: { name: string }[]; links: { source: number; target: number; value: number }[] }>({ nodes: [], links: [] });

  useEffect(() => {
    if (!data || data.length === 0) {
      setSankeyData({ nodes: [], links: [] });
      return;
    }
    // Transform the flat data into Sankey nodes and links
    const nodes = [{ name: 'Origin' }, ...data.map(d => ({ name: d.destination_name }))];
    const links = data.map((d, index) => ({
      source: 0,
      target: index + 1,
      value: Number(d.transitions) || 1,
    }));
    setSankeyData({ nodes, links });
  }, [data]);

  return (
    <div className="bg-white p-4 rounded-lg shadow">
      <h2 className="text-lg font-semibold mb-4">Alumni Flow (Where do they go?)</h2>
      {sankeyData.links.length === 0 ? (
        <div className="h-64 flex items-center justify-center text-gray-500">
          No alumni transitions recorded for this company.
        </div>
      ) : (
        <ResponsiveContainer width="100%" height={400}>
          <Sankey
            data={sankeyData}
            nodePadding={30}
            margin={{ top: 20, bottom: 20, left: 20, right: 120 }}
            link={{ stroke: '#cbd5e1' }}
          >
            <Tooltip />
          </Sankey>
        </ResponsiveContainer>
      )}
    </div>
  );
}
