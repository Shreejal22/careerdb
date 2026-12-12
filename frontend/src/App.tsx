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
import { humanize } from './labels';

const queryClient = new QueryClient();
// Cached queries belong to the previous account; drop them on sign-in/sign-out
window.addEventListener('careerdb-auth-change', () => queryClient.clear());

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
        placeholder="Search companies..."
        aria-label="Search companies"
        className="border border-slate-300 bg-slate-50 px-3 py-1.5 rounded-md text-sm w-64"
      />
      {showDropdown && (
        <ul className="absolute z-10 w-full bg-white border mt-1 rounded-md shadow-lg border-slate-200 max-h-60 overflow-y-auto">
          {isLoading ? (
            <li className="p-2 text-sm text-slate-500">Searching...</li>
          ) : results && results.length > 0 ? (
            results.map((c) => (
              <li
                key={c.id}
                className="p-2 hover:bg-slate-100 cursor-pointer"
                onMouseDown={(e) => {
                  e.preventDefault();
                  navigate(`/companies/${c.id}`);
                  setQuery('');
                  setIsOpen(false);
                }}
              >
                {c.canonical_name}{' '}
                {c.industry && <span className="text-slate-400 text-sm">({humanize(c.industry)})</span>}
              </li>
            ))
          ) : (
            <li className="p-2 text-sm text-slate-500">No matching companies found.</li>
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
    `text-sm font-medium px-3 py-1.5 rounded-md transition ${
      isActive ? 'bg-brand-50 text-brand-700' : 'text-slate-600 hover:text-slate-900 hover:bg-slate-100'
    }`;

  return (
    <header className="bg-white border-b border-slate-200 px-4 py-3 mb-8 sticky top-0 z-20">
      <div className="max-w-7xl mx-auto flex flex-wrap justify-between items-center gap-4">
        <div className="flex items-center gap-4">
          <button
            type="button"
            className="flex items-center gap-2 text-xl font-bold text-slate-900"
            onClick={() => navigate('/')}
          >
            <img src="/favicon.svg" alt="" className="h-7 w-7" />
            CareerDB
          </button>
          <CompanySearch />
        </div>

        <nav className="flex flex-wrap items-center gap-0.5">
          <NavLink to="/applications" className={navClass}>Applications</NavLink>
          <NavLink to="/review" className={navClass}>To Review</NavLink>
          <NavLink to="/compare" className={navClass}>Compare</NavLink>
          <NavLink to="/trajectory" className={navClass}>Career Paths</NavLink>
          <NavLink to="/listings" className={navClass}>Scam Check</NavLink>
          <NavLink to="/ask" className={navClass}>Ask AI</NavLink>
          <NavLink to="/settings" className={navClass}>Settings</NavLink>
          <NavLink
            to="/login"
            className={({ isActive }) =>
              `text-sm font-medium px-3 py-1.5 rounded-md transition ${
                user
                  ? isActive ? 'bg-brand-50 text-brand-700' : 'text-slate-600 hover:bg-slate-100'
                  : 'bg-brand-600 text-white hover:bg-brand-700'
              }`
            }
          >
            {user ? <span className="inline-block max-w-[9rem] truncate align-bottom">{user.email.split('@')[0]}</span> : 'Sign in'}
          </NavLink>
        </nav>
      </div>
    </header>
  );
}

const HOME_LINKS = [
  { to: '/applications', title: 'Track applications', body: 'Every job you apply to, logged automatically by the browser extension or Gmail.' },
  { to: '/compare', title: 'Compare companies', body: 'See how long people stay, how fast they get promoted, and where they go next.' },
  { to: '/trajectory', title: 'Explore career paths', body: 'Find the roles people most often move into from your current one.' },
  { to: '/listings', title: 'Check a job post', body: 'Paste a job post to spot common scam warning signs before you apply.' },
];

function Home() {
  return (
    <div className="py-10 space-y-10">
      <div className="text-center space-y-3">
        <h2 className="text-3xl font-bold text-slate-900">Your job search, in one place</h2>
        <p className="text-slate-600 max-w-xl mx-auto">
          Search for a company above, or pick where to start.
        </p>
      </div>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 max-w-3xl mx-auto">
        {HOME_LINKS.map((link) => (
          <NavLink
            key={link.to}
            to={link.to}
            className="bg-white border border-slate-200 rounded-xl p-5 shadow-sm hover:border-brand-400 hover:shadow transition"
          >
            <div className="font-semibold text-slate-900">{link.title}</div>
            <p className="text-sm text-slate-600 mt-1">{link.body}</p>
          </NavLink>
        ))}
      </div>
    </div>
  );
}

function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <div className="min-h-screen bg-slate-50">
          <div className="bg-brand-900 text-brand-50 text-center py-1.5 text-xs">
            Company insights use sample data. Company names are fictional.
          </div>

          <Header />

          <main className="max-w-7xl mx-auto px-4 pb-12">
            <Routes>
              <Route path="/" element={<Home />} />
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