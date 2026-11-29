package com.careerdb.analytics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AnalyticsService {

    private final JdbcTemplate jdbcTemplate;

    public AnalyticsService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> getHeadcount(UUID companyId) {
        String sql = "SELECT month_start, headcount FROM mv_monthly_headcount WHERE company_id = ? ORDER BY month_start";
        return jdbcTemplate.queryForList(sql, companyId);
    }

    public List<Map<String, Object>> getHiresExits(UUID companyId) {
        String sql = "SELECT month_start, hires, rehires, exits FROM mv_monthly_hires_exits WHERE company_id = ? ORDER BY month_start";
        return jdbcTemplate.queryForList(sql, companyId);
    }

    public List<Map<String, Object>> getAlumniFlow(UUID companyId) {
        String sql = """
            SELECT 
                c.canonical_name AS destination_name,
                t.transitions
            FROM mv_company_transitions t
            JOIN company c ON c.id = t.to_company_id
            WHERE t.from_company_id = ?
            ORDER BY t.transitions DESC
            LIMIT 10
        """;
        return jdbcTemplate.queryForList(sql, companyId);
    }

    public Map<String, Object> getTenureAndBoomerang(UUID companyId) {
        String sql = "SELECT completed_stints, mean_days, median_days, leavers, returners, boomerang_rate FROM mv_tenure_boomerang WHERE company_id = ?";
        return jdbcTemplate.queryForMap(sql, companyId);
    }
}