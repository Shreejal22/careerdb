import { useEffect, useState } from 'react';
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { BrowserRouter, Routes, Route, NavLink, useNavigate } from 'react-router-dom';
import { apiClient, getStoredUser, type StoredUser } from './api/client';
import { CompanyDashboard } from './CompanyDashboard';
import { TrajectoryPage } from './pages/TrajectoryPage';
import { ComparePage } from './pages/ComparePage';
import { AskPage } from './pages/AskPage';
import { LoginPage } from './pages/LoginPage';
import { ApplicationsPage } from './pages/ApplicationsPage';
import { ReviewListPage } from './pages/ReviewListPage';
import { SettingsPage } from './pages/SettingsPage';
import { ListingCheckPage } from './pages/ListingCheckPage';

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
        className="border p-2 rounded shadow-sm w-64"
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
  const [user, setUser] = useState<StoredUser | null>(() => getStoredUser());

  useEffect(() => {
    const syncAuth = () => setUser(getStoredUser());
    window.addEventListener('careerdb-auth-change', syncAuth);
    window.addEventListener('storage', syncAuth);
    return () => {
      window.removeEventListener('careerdb-auth-change', syncAuth);
      window.removeEventListener('storage', syncAuth);
    };
  }, []);

  const navClass = ({ isActive }: { isActive: boolean }) =>
    `text-sm font-medium px-3 py-1.5 rounded ${
      isActive ? 'bg-indigo-50 text-indigo-700' : 'text-gray-600 hover:text-gray-900'
    }`;

  return (
    <header className="bg-white shadow-sm p-4 mb-8">
      <div className="max-w-7xl mx-auto flex flex-wrap justify-between items-center gap-4">
        <div className="flex items-center gap-4">
          <h1
            className="text-2xl font-bold text-gray-900 cursor-pointer"
            onClick={() => navigate('/')}
          >
            CareerDB
          </h1>
          <CompanySearch />
        </div>

        <nav className="flex items-center gap-2">
          <NavLink to="/compare" className={navClass}>Compare</NavLink>
          <NavLink to="/trajectory" className={navClass}>Trajectory</NavLink>
          <NavLink to="/applications" className={navClass}>Applications</NavLink>
          <NavLink to="/review" className={navClass}>Review</NavLink>
          <NavLink to="/listings" className={navClass}>Risk Check</NavLink>
          <NavLink to="/ask" className={navClass}>Ask AI</NavLink>
          <NavLink to="/settings" className={navClass}>Settings</NavLink>
          <NavLink to="/login" className={navClass}>
            {user ? user.email.split('@')[0] : 'Sign In'}
          </NavLink>
        </nav>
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
                    Search and select a company above to view its analytics dashboard, or explore Compare, Trajectory, Applications, Risk Check, and Ask AI.
                  </div>
                }
              />
              <Route path="/companies/:id" element={<CompanyDashboard />} />
              <Route path="/compare" element={<ComparePage />} />
              <Route path="/trajectory" element={<TrajectoryPage />} />
              <Route path="/applications" element={<ApplicationsPage />} />
              <Route path="/review" element={<ReviewListPage />} />
              <Route path="/listings" element={<ListingCheckPage />} />
              <Route path="/settings" element={<SettingsPage />} />
              <Route path="/ask" element={<AskPage />} />
              <Route path="/login" element={<LoginPage />} />
            </Routes>
          </main>
        </div>
      </BrowserRouter>
    </QueryClientProvider>
  );
}

export default App;