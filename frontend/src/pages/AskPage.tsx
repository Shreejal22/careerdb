import { useState } from 'react';
import { Navigate } from 'react-router-dom';
import { BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer } from 'recharts';
import axios from 'axios';
import { apiClient, getStoredToken } from '../api/client';

interface ToolTrace {
  toolName: string;
  arguments: Record<string, unknown>;
}

interface ChartPayload {
  chartType: string;
  title: string;
  data: unknown;
}

interface AskResponse {
  answer: string;
  model: string;
  latencyMs: number;
  usedFallback?: boolean;
  toolCalls: ToolTrace[];
  chart: ChartPayload | null;
}

interface RankingRow {
  canonical_name: string;
  value: number;
  industry?: string;
}

interface AlumniRow {
  destination_name: string;
  transitions: number;
}

interface TrajectoryPayload {
  predictions?: Array<{ roleName: string; probabilityPercent: number }>;
}

const EXAMPLE_QUESTIONS = [
  'Which fintech companies have the highest boomerang rate?',
  'Top 5 companies by headcount in IT_SERVICES?',
  'Which companies have the fastest promotion speed?',
  'Compare Aranya Technologies and Meridian Infotech',
];

export function AskPage() {
  const token = getStoredToken();
  const [question, setQuestion] = useState('');
  const [loading, setLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [response, setResponse] = useState<AskResponse | null>(null);

  if (!token) {
    return <Navigate to="/login" replace />;
  }

  const submitQuestion = async (q: string) => {
    const trimmed = q.trim();
    if (!trimmed) return;
    setLoading(true);
    setErrorMsg(null);
    try {
      const res = await apiClient.post<AskResponse>('/ask', { question: trimmed });
      setResponse(res.data);
    } catch (err) {
      if (axios.isAxiosError(err)) {
        const detail = err.response?.data as { message?: string; detail?: string } | undefined;
        setErrorMsg(detail?.message || detail?.detail || err.message);
      } else {
        setErrorMsg('Failed to query assistant.');
      }
    } finally {
      setLoading(false);
    }
  };

  const renderChart = (chart: ChartPayload | null) => {
    if (!chart) return null;

    if (chart.chartType === 'RANKING' && Array.isArray(chart.data)) {
      const rows = chart.data as RankingRow[];
      if (rows.length === 0) return null;
      return (
        <div className="bg-white p-4 rounded-lg border space-y-2">
          <h4 className="font-semibold text-sm text-gray-800">{chart.title}</h4>
          <ResponsiveContainer width="100%" height={260}>
            <BarChart data={rows} layout="vertical" margin={{ left: 20, right: 20 }}>
              <CartesianGrid strokeDasharray="3 3" />
              <XAxis type="number" />
              <YAxis type="category" dataKey="canonical_name" width={160} tick={{ fontSize: 12 }} />
              <Tooltip />
              <Bar dataKey="value" fill="#4f46e5" radius={[0, 4, 4, 0]} />
            </BarChart>
          </ResponsiveContainer>
        </div>
      );
    }

    if (chart.chartType === 'ALUMNI_FLOW' && Array.isArray(chart.data)) {
      const rows = chart.data as AlumniRow[];
      if (rows.length === 0) return null;
      return (
        <div className="bg-white p-4 rounded-lg border space-y-2">
          <h4 className="font-semibold text-sm text-gray-800">{chart.title}</h4>
          <ResponsiveContainer width="100%" height={260}>
            <BarChart data={rows} layout="vertical" margin={{ left: 20, right: 20 }}>
              <CartesianGrid strokeDasharray="3 3" />
              <XAxis type="number" />
              <YAxis type="category" dataKey="destination_name" width={160} tick={{ fontSize: 12 }} />
              <Tooltip />
              <Bar dataKey="transitions" fill="#0ea5e9" radius={[0, 4, 4, 0]} />
            </BarChart>
          </ResponsiveContainer>
        </div>
      );
    }

    if (chart.chartType === 'TRAJECTORY' && chart.data && typeof chart.data === 'object') {
      const traj = chart.data as TrajectoryPayload;
      if (traj.predictions && traj.predictions.length > 0) {
        return (
          <div className="bg-white p-4 rounded-lg border space-y-2">
            <h4 className="font-semibold text-sm text-gray-800">{chart.title}</h4>
            <ResponsiveContainer width="100%" height={240}>
              <BarChart data={traj.predictions} layout="vertical" margin={{ left: 20, right: 20 }}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis type="number" domain={[0, 100]} unit="%" />
                <YAxis type="category" dataKey="roleName" width={160} tick={{ fontSize: 12 }} />
                <Tooltip />
                <Bar dataKey="probabilityPercent" fill="#6366f1" radius={[0, 4, 4, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        );
      }
    }

    return (
      <div className="bg-gray-50 p-4 rounded-lg border">
        <h4 className="font-semibold text-sm text-gray-800 mb-2">{chart.title}</h4>
        <pre className="text-xs overflow-x-auto">{JSON.stringify(chart.data, null, 2)}</pre>
      </div>
    );
  };

  return (
    <div className="space-y-6">
      <div className="bg-white p-6 rounded-lg shadow space-y-4">
        <h2 className="text-2xl font-bold text-gray-900">Ask-the-Data Assistant</h2>
        <p className="text-sm text-gray-600">
          Natural-language analytics powered by tool calling over 6 fixed, validated functions.
          The LLM never writes or executes SQL, and all outputs enforce k = 5 k-anonymity.
        </p>

        <div className="flex flex-wrap gap-2">
          {EXAMPLE_QUESTIONS.map((ex) => (
            <button
              key={ex}
              type="button"
              onClick={() => {
                setQuestion(ex);
                void submitQuestion(ex);
              }}
              className="text-xs bg-indigo-50 hover:bg-indigo-100 text-indigo-700 px-3 py-1.5 rounded-full"
            >
              {ex}
            </button>
          ))}
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            void submitQuestion(question);
          }}
          className="flex gap-2"
        >
          <input
            type="text"
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            placeholder="Ask a question about companies, tenure, boomerangs, or roles..."
            className="flex-1 border rounded p-2"
          />
          <button
            type="submit"
            disabled={loading || !question.trim()}
            className="bg-indigo-600 text-white px-4 py-2 rounded font-medium disabled:opacity-50"
          >
            {loading ? 'Asking...' : 'Ask'}
          </button>
        </form>
      </div>

      {errorMsg && (
        <div className="bg-amber-50 border border-amber-200 text-amber-900 p-4 rounded-lg text-sm">
          {errorMsg}
        </div>
      )}

      {response && (
        <div className="bg-white p-6 rounded-lg shadow space-y-4">
          <div className="flex flex-wrap justify-between items-center gap-2 text-xs text-gray-500">
            <span>
              Mode:{' '}
              <span className="font-medium text-gray-700">{response.model}</span>
            </span>
            <span>Latency: {response.latencyMs} ms</span>
          </div>

          <div className="text-gray-800 whitespace-pre-line">{response.answer}</div>

          {response.toolCalls.length > 0 && (
            <div className="space-y-1">
              <p className="text-xs font-semibold text-gray-600">Validated Tool Calls</p>
              <div className="flex flex-wrap gap-2">
                {response.toolCalls.map((tc, idx) => (
                  <span key={`${tc.toolName}-${idx}`} className="text-xs font-mono bg-gray-100 px-2 py-1 rounded">
                    {tc.toolName}({JSON.stringify(tc.arguments)})
                  </span>
                ))}
              </div>
            </div>
          )}

          {renderChart(response.chart)}
        </div>
      )}
    </div>
  );
}
