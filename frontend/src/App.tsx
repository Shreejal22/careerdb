import { useState } from 'react';
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { BrowserRouter, Routes, Route, useNavigate } from 'react-router-dom';
import { apiClient } from './api/client';
import { CompanyDashboard } from './CompanyDashboard';

const queryClient = new QueryClient();

interface SearchResult {
  id: string;
  canonical_name: string;
  industry: string | null;
  match_score: number;
}

function CompanySearch() {
  const [query, setQuery] = useState('');
  const [isOpen, setIsOpen] = useState(false);
  const navigate = useNavigate();

  const trimmed = query.trim();
  const { data: results, isLoading } = useQuery<SearchResult[]>({
    queryKey: ['search', trimmed],
    queryFn: () =>
        apiClient
            // FIXED: Changed from `/search?q=...` to `/search/companies?q=...`
            .get<SearchResult[]>(`/search/companies?q=${encodeURIComponent(trimmed)}`)
            .then((res) => res.data),
    enabled: trimmed.length >= 2,
  });

  const showDropdown = isOpen && trimmed.length >= 2;

  return (
      <div className="relative">
        <input
            type="text"
            value={query}
            onFocus={() => setIsOpen(true)}
            onBlur={() => setTimeout(() => setIsOpen(false), 150)}
            onChange={(e) => {
              setQuery(e.target.value);
              setIsOpen(true);
            }}
            onKeyDown={(e) => {
              if (e.key === 'Escape') {
                setIsOpen(false);
              } else if (e.key === 'Enter' && results && results.length > 0) {
                navigate(`/companies/${results[0].id}`);
                setQuery('');
                setIsOpen(false);
              }
            }}
            placeholder="Search companies (e.g., Meridain)..."
            aria-label="Search companies"
            className="border p-2 rounded shadow-sm w-72"
        />
        {showDropdown && (
            <ul className="absolute z-10 w-full bg-white border mt-1 rounded shadow-lg max-h-60 overflow-y-auto">
              {isLoading ? (
                  <li className="p-2 text-sm text-gray-500">Searching...</li>
              ) : results && results.length > 0 ? (
                  results.map((c) => (
                      <li
                          key={c.id}
                          className="p-2 hover:bg-gray-100 cursor-pointer"
                          onMouseDown={(e) => {
                            e.preventDefault();
                            navigate(`/companies/${c.id}`);
                            setQuery('');
                            setIsOpen(false);
                          }}
                      >
                        {c.canonical_name}{' '}
                        {c.industry && <span className="text-gray-400 text-sm">({c.industry})</span>}
                      </li>
                  ))
              ) : (
                  <li className="p-2 text-sm text-gray-500">No matching companies found.</li>
              )}
            </ul>
        )}
      </div>
  );
}

function Header() {
  const navigate = useNavigate();

  return (
      <header className="bg-white shadow-sm p-4 mb-8">
        <div className="max-w-7xl mx-auto flex justify-between items-center">
          <div className="flex items-center gap-4">
            <h1
                className="text-2xl font-bold text-gray-900 cursor-pointer"
                onClick={() => navigate('/')}
            >
              CareerDB
            </h1>
            <CompanySearch />
          </div>
        </div>
      </header>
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

            <Header />

            {/* Main Content */}
            <main className="max-w-7xl mx-auto px-4 pb-12">
              <Routes>
                <Route
                    path="/"
                    element={
                      <div className="text-center py-20 text-gray-500">
                        Search and select a company above to view its analytics dashboard.
                      </div>
                    }
                />
                <Route path="/companies/:id" element={<CompanyDashboard />} />
              </Routes>
            </main>
          </div>
        </BrowserRouter>
      </QueryClientProvider>
  );
}

export default App;