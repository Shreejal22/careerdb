import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer } from 'recharts';
import { apiClient } from '../api/client';

interface RoleOption {
  id: string;
  name: string;
  family: string;
  level: number;
}

interface NextRolePrediction {
  roleId: string;
  roleName: string;
  family: string;
  level: number;
  transitionCount: number;
  probability: number;
  probabilityPercent: number;
}

interface PredictResponse {
  currentRoleId: string;
  currentRoleName: string;
  currentFamily: string;
  currentLevel: number;
  requestedIndustry: string | null;
  backoffLevel: string;
  sampleSize: number;
  suppressed: boolean;
  predictions: NextRolePrediction[];
  explanation: string;
  explanationSource: string;
  groundedCheckPassed: boolean;
}

interface EvaluationResponse {
  splitDate: string;
  trainTransitions: number;
  testTransitions: number;
  top1Accuracy: number;
  top3Accuracy: number;
  baselineTop1Accuracy: number;
  baselineTop3Accuracy: number;
  baselineRoleName: string;
}

const INDUSTRIES = [
  '',
  'IT_SERVICES',
  'CONSULTING',
  'PRODUCT',
  'FINTECH',
  'ECOMMERCE',
  'FOOD_DELIVERY',
  'HARDWARE',
];

export function TrajectoryPage() {
  const [selectedRoleId, setSelectedRoleId] = useState('');
  const [industry, setIndustry] = useState('');

  const { data: roles, isLoading: loadingRoles } = useQuery<RoleOption[]>({
    queryKey: ['roles'],
    queryFn: () => apiClient.get<RoleOption[]>('/roles').then((res) => res.data),
  });

  const activeRoleId = selectedRoleId || (roles && roles.length > 0 ? roles[0].id : '');

  const { data: prediction, isLoading: loadingPrediction, isError: errorPrediction } =
    useQuery<PredictResponse>({
      queryKey: ['trajectory', activeRoleId, industry],
      queryFn: () =>
        apiClient
          .post<PredictResponse>('/trajectory/predict', {
            roleId: activeRoleId,
            industry: industry || null,
            limit: 5,
          })
          .then((res) => res.data),
      enabled: !!activeRoleId,
    });

  const { data: evaluation } = useQuery<EvaluationResponse>({
    queryKey: ['trajectory-eval'],
    queryFn: () => apiClient.get<EvaluationResponse>('/trajectory/evaluation').then((res) => res.data),
  });

  return (
    <div className="space-y-6">
      <div className="bg-white p-6 rounded-xl shadow-sm border border-slate-200 space-y-4">
        <h2 className="text-2xl font-bold text-slate-900">Career Paths</h2>
        <p className="text-sm text-slate-600">
          Pick your current role to see which roles people most often move into next.
        </p>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1" htmlFor="role-select">
              Current Role
            </label>
            <select
              id="role-select"
              value={activeRoleId}
              onChange={(e) => setSelectedRoleId(e.target.value)}
              disabled={loadingRoles}
              className="w-full border rounded p-2"
            >
              {roles?.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.name} ({r.family}, L{r.level})
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1" htmlFor="industry-select">
              Industry (Optional)
            </label>
            <select
              id="industry-select"
              value={industry}
              onChange={(e) => setIndustry(e.target.value)}
              className="w-full border rounded p-2"
            >
              {INDUSTRIES.map((ind) => (
                <option key={ind || 'ALL'} value={ind}>
                  {ind || 'All Industries'}
                </option>
              ))}
            </select>
          </div>
        </div>
      </div>

      {loadingPrediction ? (
        <div className="bg-white p-6 rounded-xl shadow-sm border border-slate-200 text-slate-500">Computing transition probabilities...</div>
      ) : errorPrediction ? (
        <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
          Failed to compute trajectory predictions.
        </div>
      ) : prediction ? (
        <div className="bg-white p-6 rounded-xl shadow-sm border border-slate-200 space-y-6">
          <div className="flex flex-wrap justify-between items-center gap-2">
            <div>
              <h3 className="text-lg font-semibold">
                Likely Next Roles from {prediction.currentRoleName}
              </h3>
              <p className="text-xs text-slate-500">
                Based on {prediction.sampleSize} career moves
              </p>
            </div>
          </div>

          <div className="bg-slate-50 border rounded p-4 text-sm text-slate-800">
            {prediction.explanation}
          </div>

          {prediction.suppressed || prediction.predictions.length === 0 ? (
            <div className="text-sm text-slate-500 py-4">
              Not enough data yet for this role.
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6 items-center">
              <div className="space-y-3">
                {prediction.predictions.map((p) => (
                  <div key={p.roleId} className="border rounded p-3">
                    <div className="flex justify-between text-sm font-medium">
                      <span>
                        {p.roleName}{' '}
                        <span className="text-xs text-slate-400">({p.family}, level {p.level})</span>
                      </span>
                      <span>{p.probabilityPercent}%</span>
                    </div>
                    <div className="w-full bg-slate-200 h-2 rounded mt-2 overflow-hidden">
                      <div
                        className="bg-brand-600 h-2 rounded"
                        style={{ width: `${Math.min(100, p.probabilityPercent)}%` }}
                      />
                    </div>
                    <p className="text-xs text-slate-500 mt-1">{p.transitionCount} people made this move</p>
                  </div>
                ))}
              </div>

              <ResponsiveContainer width="100%" height={260}>
                <BarChart data={prediction.predictions} layout="vertical" margin={{ left: 20, right: 20 }}>
                  <CartesianGrid strokeDasharray="3 3" />
                  <XAxis type="number" domain={[0, 100]} unit="%" />
                  <YAxis type="category" dataKey="roleName" width={140} tick={{ fontSize: 12 }} />
                  <Tooltip formatter={(val: number | string | readonly (number | string)[] | undefined) => [`${val}%`, 'Chance']} />
                  <Bar dataKey="probabilityPercent" fill="#0d9488" radius={[0, 4, 4, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>
      ) : null}

      {evaluation && evaluation.testTransitions > 0 && (
        <div className="bg-white p-6 rounded-xl shadow-sm border border-slate-200 space-y-2">
          <h3 className="text-base font-semibold text-slate-900">How accurate is this?</h3>
          <p className="text-sm text-slate-600">
            When we tested on past career moves, the role people actually moved into was our top pick{' '}
            <strong>{(evaluation.top1Accuracy * 100).toFixed(0)}%</strong> of the time and in our top 3{' '}
            <strong>{(evaluation.top3Accuracy * 100).toFixed(0)}%</strong> of the time.
          </p>
        </div>
      )}
    </div>
  );
}
