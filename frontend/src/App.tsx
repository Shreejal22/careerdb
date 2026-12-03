import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { BrowserRouter, Routes, Route, useNavigate } from 'react-router-dom';
import { apiClient } from './api/client';
import { CompanyDashboard } from './CompanyDashboard';

const queryClient = new QueryClient();

// A simple search component that navigates on selection
function CompanySearch() {
  const navigate = useNavigate();
  const { data: companies, isLoading } = useQuery({
    queryKey: ['companies'],
    queryFn: () => apiClient.get('/companies').then(res => res.data),
  });

  if (isLoading) return <div>Loading...</div>;

  return (
      <select
          className="border p-2 rounded shadow-sm w-64"
          onChange={(e) => {
            if (e.target.value) {
              navigate(`/companies/${e.target.value}`);
            }
          }}
          defaultValue=""
      >
        <option value="" disabled>Select a company...</option>
        {companies?.map((c: any) => (
            <option key={c.id} value={c.id}>
              {c.canonicalName} ({c.industry})
            </option>
        ))}
      </select>
  );
}

function App() {
  return (
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <div className="min-h-screen bg-gray-100">
            {/* Global Synthetic Data Banner */}
            <div className="bg-yellow-100 text-yellow-800 text-center py-2 text-sm font-medium">
              ⚠️ This dataset is synthetic. All company names are fictional.
            </div>

            {/* Header */}
            <header className="bg-white shadow-sm p-4 mb-8">
              <div className="max-w-7xl mx-auto flex justify-between items-center">
                <div className="flex items-center gap-4">
                  <h1
                      className="text-2xl font-bold text-gray-900 cursor-pointer"
                      onClick={() => window.location.href = '/'}
                  >
                    CareerDB
                  </h1>
                  <CompanySearch />
                </div>
              </div>
            </header>

            {/* Main Content */}
            <main className="max-w-7xl mx-auto px-4 pb-12">
              <Routes>
                <Route path="/" element={<div className="text-center py-20 text-gray-500">Select a company to view its dashboard.</div>} />
                <Route path="/companies/:id" element={<CompanyDashboard />} />
              </Routes>
            </main>
          </div>
        </BrowserRouter>
      </QueryClientProvider>
  );
}

export default App;