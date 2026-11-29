import { useQuery } from '@tanstack/react-query';
import { apiClient } from './api/client';
import { HeadcountChart } from './components/HeadcountChart';
import { HiresExitsChart } from './components/HiresExitsChart';
import { AlumniFlowChart } from './components/AlumniFlowChart';
import { TenureCard } from './components/TenureCard';
import { useState } from 'react';

const COMPANIES = [
  { id: 'd89bcf6b-80ba-4d74-a891-cfd2f32654d3', name: 'Aranya Technologies' },
  { id: 'de43512c-ffd0-463e-abf3-dd9a41e5493e', name: 'PayVeda' },
  { id: '00ae1e7e-39d6-4edd-bc99-9a285aa2f0c6', name: 'Meridian Infotech' },
  { id: '857b9c96-873e-49ad-81e4-8569edd5f895', name: 'Halden Global Consulting' },
  { id: '4ec5e45f-872f-4e3d-8ffc-365be46373c9', name: 'QuickNest' },
];

const DEFAULT_COMPANY_ID = 'd89bcf6b-80ba-4d74-a891-cfd2f32654d3'; 

function App() {
  const [companyId, setCompanyId] = useState(DEFAULT_COMPANY_ID);

  const { data: headcount, isLoading: loadingHeadcount } = useQuery({
    queryKey: ['headcount', companyId],
    queryFn: () => apiClient.get(`/analytics/companies/${companyId}/headcount`).then(res => res.data),
    enabled: Boolean(companyId),
  });

  const { data: hiresExits, isLoading: loadingHiresExits } = useQuery({
    queryKey: ['hires-exits', companyId],
    queryFn: () => apiClient.get(`/analytics/companies/${companyId}/hires-exits`).then(res => res.data),
    enabled: Boolean(companyId),
  });

  const { data: alumniFlow, isLoading: loadingAlumniFlow } = useQuery({
    queryKey: ['alumni-flow', companyId],
    queryFn: () => apiClient.get(`/analytics/companies/${companyId}/alumni-flow`).then(res => res.data),
    enabled: Boolean(companyId),
  });

  const { data: tenure, isLoading: loadingTenure } = useQuery({
    queryKey: ['tenure', companyId],
    queryFn: () => apiClient.get(`/analytics/companies/${companyId}/tenure-boomerang`).then(res => res.data),
    enabled: Boolean(companyId),
  });

  const selectedPreset = COMPANIES.find(c => c.id === companyId);

  return (
    <div className="min-h-screen bg-gray-100 p-8">
      <div className="max-w-7xl mx-auto">
        <header className="mb-8 flex flex-col md:flex-row md:justify-between md:items-center gap-4">
          <div>
            <h1 className="text-3xl font-bold text-gray-900">CareerDB Dashboard</h1>
            <p className="text-gray-600 mt-1">
              Active Company: <span className="font-semibold text-gray-800">{selectedPreset ? selectedPreset.name : companyId}</span>
            </p>
          </div>
          
          <div className="flex flex-col sm:flex-row gap-2">
            <select
              value={COMPANIES.some(c => c.id === companyId) ? companyId : 'custom'}
              onChange={(e) => {
                if (e.target.value !== 'custom') {
                  setCompanyId(e.target.value);
                }
              }}
              className="border border-gray-300 bg-white p-2 rounded shadow-sm text-sm"
            >
              {COMPANIES.map(c => (
                <option key={c.id} value={c.id}>{c.name}</option>
              ))}
              <option value="custom">Custom UUID...</option>
            </select>

            <input
              type="text"
              value={companyId}
              onChange={(e) => setCompanyId(e.target.value)}
              className="border border-gray-300 bg-white p-2 rounded shadow-sm w-full sm:w-80 font-mono text-sm"
              placeholder="Enter Company UUID"
            />
          </div>
        </header>

        <div className="mb-6">
          {loadingTenure ? (
            <div className="bg-white p-6 rounded-lg shadow text-gray-500">Loading metrics...</div>
          ) : (
            <TenureCard data={tenure} />
          )}
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-6 mb-6">
          {loadingHeadcount ? (
            <div className="bg-white p-6 rounded-lg shadow text-gray-500">Loading headcount...</div>
          ) : (
            <HeadcountChart data={headcount || []} />
          )}
          {loadingHiresExits ? (
            <div className="bg-white p-6 rounded-lg shadow text-gray-500">Loading hires/exits...</div>
          ) : (
            <HiresExitsChart data={hiresExits || []} />
          )}
        </div>

        <div className="mb-6">
          {loadingAlumniFlow ? (
            <div className="bg-white p-6 rounded-lg shadow text-gray-500">Loading alumni flow...</div>
          ) : (
            <AlumniFlowChart data={alumniFlow || []} />
          )}
        </div>
      </div>
    </div>
  );
}

export default App;
