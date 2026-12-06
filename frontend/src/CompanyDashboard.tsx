import { useQuery } from '@tanstack/react-query';
import { apiClient } from './api/client';
import { HeadcountChart } from './components/HeadcountChart';
import { HiresExitsChart } from './components/HiresExitsChart';
import { AlumniFlowChart } from './components/AlumniFlowChart';
import { TenureCard } from './components/TenureCard';
import { useParams } from 'react-router-dom';

interface CompanySummary {
    id: string;
    canonicalName: string;
    industry: string | null;
    synthetic: boolean;
}

export function CompanyDashboard() {
    const { id: companyId } = useParams<{ id: string }>();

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
            <div className="text-center py-20 text-gray-500">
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

    return (
        <div className="space-y-6">
            <div className="bg-white p-4 rounded-lg shadow flex flex-wrap items-center justify-between gap-2">
                {loadingCompany ? (
                    <div className="text-gray-500">Loading company...</div>
                ) : (
                    <div>
                        <h2 className="text-2xl font-bold text-gray-900">{company?.canonicalName}</h2>
                        {company?.industry && (
                            <p className="text-sm text-gray-500">Industry: {company.industry}</p>
                        )}
                    </div>
                )}
            </div>

            <div className="mb-6">
                {loadingTenure ? (
                    <div className="bg-white p-4 rounded-lg shadow text-gray-500">Loading tenure metrics...</div>
                ) : errorTenure ? (
                    <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                        Failed to load tenure and boomerang metrics.
                    </div>
                ) : (
                    <TenureCard data={tenure} />
                )}
            </div>

            <div className="grid grid-cols-1 md:grid-cols-2 gap-6 mb-6">
                {loadingHeadcount ? (
                    <div className="bg-white p-4 rounded-lg shadow text-gray-500">Loading headcount...</div>
                ) : errorHeadcount ? (
                    <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                        Failed to load headcount series.
                    </div>
                ) : (
                    <HeadcountChart data={headcount || []} />
                )}

                {loadingHiresExits ? (
                    <div className="bg-white p-4 rounded-lg shadow text-gray-500">Loading hires &amp; exits...</div>
                ) : errorHiresExits ? (
                    <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                        Failed to load hires vs exits series.
                    </div>
                ) : (
                    <HiresExitsChart data={hiresExits || []} />
                )}
            </div>

            <div className="mb-6">
                {loadingAlumniFlow ? (
                    <div className="bg-white p-4 rounded-lg shadow text-gray-500">Loading alumni flow...</div>
                ) : errorAlumniFlow ? (
                    <div className="bg-red-50 border border-red-200 text-red-700 p-4 rounded-lg">
                        Failed to load alumni flow.
                    </div>
                ) : (
                    <AlumniFlowChart data={alumniFlow || []} companyName={company?.canonicalName} />
                )}
            </div>
        </div>
    );
}