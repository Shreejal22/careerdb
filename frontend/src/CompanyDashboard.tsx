import { useQuery } from '@tanstack/react-query';
import { apiClient } from './api/client';
import { HeadcountChart } from './components/HeadcountChart';
import { HiresExitsChart } from './components/HiresExitsChart';
import { AlumniFlowChart } from './components/AlumniFlowChart';
import { TenureCard } from './components/TenureCard';
import { useParams } from 'react-router-dom';

export function CompanyDashboard() {
    // Get the company ID from the URL (e.g., /companies/123)
    const { id: companyId } = useParams<{ id: string }>();

    const { data: headcount, isLoading: loadingHeadcount } = useQuery({
        queryKey: ['headcount', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/headcount`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: hiresExits, isLoading: loadingHiresExits } = useQuery({
        queryKey: ['hires-exits', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/hires-exits`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: alumniFlow, isLoading: loadingAlumniFlow } = useQuery({
        queryKey: ['alumni-flow', companyId],
        queryFn: () => apiClient.get(`/analytics/companies/${companyId}/alumni-flow`).then(res => res.data),
        enabled: !!companyId,
    });

    const { data: tenure, isLoading: loadingTenure } = useQuery({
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

    return (
        <div className="space-y-6">
            <div className="mb-6">
                {loadingTenure ? <div>Loading...</div> : <TenureCard data={tenure} />}
            </div>

            <div className="grid grid-cols-1 md:grid-cols-2 gap-6 mb-6">
                {loadingHeadcount ? <div>Loading...</div> : <HeadcountChart data={headcount || []} />}
                {loadingHiresExits ? <div>Loading...</div> : <HiresExitsChart data={hiresExits || []} />}
            </div>

            <div className="mb-6">
                {loadingAlumniFlow ? <div>Loading...</div> : <AlumniFlowChart data={alumniFlow || []} />}
            </div>
        </div>
    );
}