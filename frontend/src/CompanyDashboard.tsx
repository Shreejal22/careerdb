import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiClient } from './api/client';
import { HeadcountChart } from './components/HeadcountChart';
import { HiresExitsChart } from './components/HiresExitsChart';
import { AlumniFlowChart } from './components/AlumniFlowChart';
import { TenureCard } from './components/TenureCard';
import { PromotionChart } from './components/PromotionChart';
import { useParams } from 'react-router-dom';

interface CompanySummary {
    id: string;
    canonicalName: string;
    industry: string | null;
    synthetic: boolean;
}

type DashboardTab = 'all' | 'overview' | 'hiring' | 'alumni' | 'tenure' | 'promotion';

export function CompanyDashboard() {
    const { id: companyId } = useParams<{ id: string }>();
    const [activeTab, setActiveTab] = useState<DashboardTab>('all');

    const { data: company, isLoading: loadingCompany, isError: errorCompany } = useQuery<CompanySummary>({
        queryKey: ['company', companyId],
        queryFn: () => apiClient.get<CompanySummary>(`/companies/${companyId}`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: headcount, isLoading: loadingHeadcount, isError: errorHeadcount } = useQuery({
        queryKey: ['headcount', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/headcount`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: hiresExits, isLoading: loadingHiresExits, isError: errorHiresExits } = useQuery({
        queryKey: ['hires-exits', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/hires-exits`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: alumniFlow, isLoading: loadingAlumniFlow, isError: errorAlumniFlow } = useQuery({
        queryKey: ['alumni-flow', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/alumni-flow`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: tenure, isLoading: loadingTenure, isError: errorTenure } = useQuery({
        queryKey: ['tenure', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/tenure-boomerang`).then(res => res.data),
        enabled: !!companyId,
    });

    if (!companyId) {
        return (
            <div className="text-center py-20 text-slate-500">
                <h2 className="text-2xl font-bold mb-2">No company selected</h2>
                <p>Please use the search bar above to select a company.</p>
            </div>
        );
    }

    if (errorCompany) {
        return (
            <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                Failed to load company details. Please verify the company ID or try another search.
            </div>
        );
    }

    const tabs: { key: DashboardTab; label: string }[] = [
        { key: 'all', label: 'All Sections' },
        { key: 'overview', label: 'Headcount' },
        { key: 'hiring', label: 'Hiring vs Exits' },
        { key: 'alumni', label: 'Where People Go' },
        { key: 'tenure', label: 'How Long People Stay' },
        { key: 'promotion', label: 'Promotion Speed' },
    ];

    const show = (tab: DashboardTab) => activeTab === 'all' || activeTab === tab;

    return (
        <div className="space-y-6">
            <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200 flex flex-wrap items-center justify-between gap-4">
                {loadingCompany ? (
                    <div className="text-slate-500">Loading company...</div>
                ) : (
                    <div>
                        <h2 className="text-2xl font-bold text-slate-900">{company?.canonicalName}</h2>
                        {company?.industry && (
                            <p className="text-sm text-slate-500">Industry: {company.industry}</p>
                        )}
                    </div>
                )}

                <div className="flex flex-wrap gap-1">
                    {tabs.map((tab) => (
                        <button
                            key={tab.key}
                            type="button"
                            onClick={() => setActiveTab(tab.key)}
                            className={`px-3 py-1.5 rounded text-sm font-medium transition ${
                                activeTab === tab.key
                                    ? 'bg-brand-600 text-white'
                                    : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                            }`}
                        >
                            {tab.label}
                        </button>
                    ))}
                </div>
            </div>

            {show('tenure') && (
                <div>
                    {loadingTenure ? (
                        <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200 text-slate-500">Loading tenure metrics...</div>
                    ) : errorTenure ? (
                        <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                            Could not load this section.
                        </div>
                    ) : (
                        <TenureCard data={tenure} />
                    )}
                </div>
            )}

            {(show('overview') || show('hiring')) && (
                <div className={`grid grid-cols-1 ${activeTab === 'all' ? 'md:grid-cols-2' : ''} gap-6`}>
                    {show('overview') && (
                        loadingHeadcount ? (
                            <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200 text-slate-500">Loading headcount...</div>
                        ) : errorHeadcount ? (
                            <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                                Failed to load headcount series.
                            </div>
                        ) : (
                            <HeadcountChart data={headcount || []} />
                        )
                    )}

                    {show('hiring') && (
                        loadingHiresExits ? (
                            <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200 text-slate-500">Loading hires &amp; exits...</div>
                        ) : errorHiresExits ? (
                            <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                                Failed to load hires vs exits series.
                            </div>
                        ) : (
                            <HiresExitsChart data={hiresExits || []} />
                        )
                    )}
                </div>
            )}

            {show('promotion') && <PromotionChart companyId={companyId} />}

            {show('alumni') && (
                <div>
                    {loadingAlumniFlow ? (
                        <div className="bg-white p-4 rounded-xl shadow-sm border border-slate-200 text-slate-500">Loading alumni flow...</div>
                    ) : errorAlumniFlow ? (
                        <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                            Failed to load alumni flow.
                        </div>
                    ) : (
                        <AlumniFlowChart data={alumniFlow || []} companyName={company?.canonicalName} />
                    )}
                </div>
            )}
        </div>
    );
}