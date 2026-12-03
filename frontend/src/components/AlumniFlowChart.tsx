import { Sankey, Tooltip, Layer, Rectangle, ResponsiveContainer } from 'recharts';
import { useState, useEffect } from 'react';

interface AlumniFlowData {
  destination_name: string;
  transitions: number;
}

const CustomNode = (props: any) => {
  const { x, y, width, height, index, payload, containerWidth } = props;
  const isOut = x + width + 6 > containerWidth;
  return (
      <Layer key={`CustomNode${index}`}>
        <Rectangle x={x} y={y} width={width} height={height} fill="#8884d8" fillOpacity="1" />
        <text
            textAnchor={isOut ? 'end' : 'start'}
            x={isOut ? x - 6 : x + width + 6}
            y={y + height / 2}
            fontSize="12"
            stroke="#333"
            dominantBaseline="middle"
        >
          {payload.name}
        </text>
      </Layer>
  );
};

export function AlumniFlowChart({ data }: { data: AlumniFlowData[] }) {
  const [sankeyData, setSankeyData] = useState<{ nodes: { name: string }[]; links: { source: number; target: number; value: number }[] }>({ nodes: [], links: [] });

  useEffect(() => {
    if (!data || data.length === 0) {
      setSankeyData({ nodes: [], links: [] });
      return;
    }

    const nodes = [{ name: 'Current Company' }, ...data.map(d => ({ name: d.destination_name }))];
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
                  node={<CustomNode />}
                  nodePadding={30}
                  margin={{ top: 20, bottom: 20, left: 20, right: 150 }}
                  link={{ stroke: '#cbd5e1' }}
              >
                <Tooltip />
              </Sankey>
            </ResponsiveContainer>
        )}
      </div>
  );
}