package com.careerdb.analytics;

import com.careerdb.company.Company;
import com.careerdb.company.CompanyRepository;
import com.careerdb.promotion.PromotionService;
import com.careerdb.promotion.PromotionService.PromotionBenchmarkResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Side-by-side company comparison (F5) and ranked top-companies queries for F9 tools.
 */
@Service
public class CompanyComparisonService {

    private static final int K_ANONYMITY = 5;

    private final CompanyRepository companyRepository;
    private final AnalyticsService analyticsService;
    private final PromotionService promotionService;
    private final JdbcTemplate jdbcTemplate;

    public CompanyComparisonService(
            CompanyRepository companyRepository,
            AnalyticsService analyticsService,
            PromotionService promotionService,
            JdbcTemplate jdbcTemplate
    ) {
        this.companyRepository = companyRepository;
        this.analyticsService = analyticsService;
        this.promotionService = promotionService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public Map<String, Object> getCompanySnapshot(UUID companyId) {
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Company not found: " + companyId));

        List<Map<String, Object>> headcountSeries = analyticsService.getHeadcount(companyId);
        Object latestHeadcount = null;
        boolean headcountSuppressed = true;
        if (!headcountSeries.isEmpty()) {
            Map<String, Object> latest = headcountSeries.get(headcountSeries.size() - 1);
            latestHeadcount = latest.get("headcount");
            headcountSuppressed = Boolean.TRUE.equals(latest.get("suppressed"));
        }

        Map<String, Object> tenure = analyticsService.getTenureAndBoomerang(companyId);
        PromotionBenchmarkResponse promotion = promotionService.getPromotionBenchmark(companyId, 1, 3);
        List<Map<String, Object>> topAlumni = analyticsService.getAlumniFlow(companyId, 5);

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("companyId", company.getId());
        snapshot.put("canonicalName", company.getCanonicalName());
        snapshot.put("industry", company.getIndustry());
        snapshot.put("latestHeadcount", latestHeadcount);
        snapshot.put("headcountSuppressed", headcountSuppressed);
        snapshot.put("headcountSeries", headcountSeries);
        snapshot.put("tenureAndBoomerang", tenure);
        snapshot.put("promotionBenchmark", Map.of(
                "fromLevel", 1,
                "toLevel", 3,
                "medianMonths", promotion.medianMonths() != null ? promotion.medianMonths() : "N/A",
                "sampleSize", promotion.sampleSize(),
                "suppressed", promotion.suppressed()
        ));
        snapshot.put("topAlumni", topAlumni);
        return snapshot;
    }

    public Map<String, Object> compareCompanies(UUID companyAId, UUID companyBId) {
        if (companyAId.equals(companyBId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select two distinct companies to compare");
        }
        Map<String, Object> companyA = getCompanySnapshot(companyAId);
        Map<String, Object> companyB = getCompanySnapshot(companyBId);

        return Map.of(
                "companyA", companyA,
                "companyB", companyB
        );
    }

    public List<Map<String, Object>> topCompaniesBy(TopMetric metric, String industry, int limit) {
        int clampedLimit = Math.max(1, Math.min(20, limit));
        String normalizedIndustry = (industry != null && !industry.isBlank())
                ? industry.trim().toUpperCase(Locale.ROOT)
                : null;

        return switch (metric) {
            case HEADCOUNT -> {
                String sql = """
                    WITH latest AS (
                        SELECT MAX(month_start) AS max_month FROM mv_monthly_headcount
                    )
                    SELECT c.id AS company_id, c.canonical_name, c.industry, mh.headcount AS value
                    FROM mv_monthly_headcount mh
                    JOIN latest l ON mh.month_start = l.max_month
                    JOIN company c ON c.id = mh.company_id
                    WHERE mh.headcount >= ?
                      AND (?::text IS NULL OR UPPER(c.industry) = ?)
                    ORDER BY mh.headcount DESC NULLS LAST, c.canonical_name ASC
                    LIMIT ?
                """;
                yield jdbcTemplate.queryForList(sql, K_ANONYMITY, normalizedIndustry, normalizedIndustry, clampedLimit);
            }
            case BOOMERANG_RATE -> {
                String sql = """
                    SELECT c.id AS company_id, c.canonical_name, c.industry,
                           ROUND(COALESCE(tb.boomerang_rate, 0)::numeric, 2) AS value,
                           tb.leavers AS sample_size
                    FROM mv_tenure_boomerang tb
                    JOIN company c ON c.id = tb.company_id
                    WHERE tb.leavers >= ?
                      AND (?::text IS NULL OR UPPER(c.industry) = ?)
                    ORDER BY COALESCE(tb.boomerang_rate, 0) DESC, c.canonical_name ASC
                    LIMIT ?
                """;
                yield jdbcTemplate.queryForList(sql, K_ANONYMITY, normalizedIndustry, normalizedIndustry, clampedLimit);
            }
            case MEDIAN_TENURE -> {
                String sql = """
                    SELECT c.id AS company_id, c.canonical_name, c.industry,
                           ROUND((tb.median_days / 30.4375)::numeric, 1) AS value,
                           tb.completed_stints AS sample_size
                    FROM mv_tenure_boomerang tb
                    JOIN company c ON c.id = tb.company_id
                    WHERE tb.completed_stints >= ?
                      AND (?::text IS NULL OR UPPER(c.industry) = ?)
                    ORDER BY tb.median_days DESC NULLS LAST, c.canonical_name ASC
                    LIMIT ?
                """;
                yield jdbcTemplate.queryForList(sql, K_ANONYMITY, normalizedIndustry, normalizedIndustry, clampedLimit);
            }
            case FASTEST_PROMOTION -> {
                String sql = """
                    WITH promo AS (
                        SELECT
                            e1.company_id,
                            e1.person_id,
                            MIN(e1.start_date) AS obs_start
                        FROM employment e1
                        JOIN person p ON p.id = e1.person_id
                        JOIN role_canonical r1 ON r1.id = e1.role_id
                        WHERE p.deleted_at IS NULL AND r1.level = 1
                        GROUP BY e1.company_id, e1.person_id
                    ),
                    reached AS (
                        SELECT
                            pr.company_id,
                            pr.person_id,
                            MIN(e2.start_date - pr.obs_start) AS days_to_l3
                        FROM promo pr
                        JOIN employment e2 ON e2.person_id = pr.person_id AND e2.company_id = pr.company_id
                        JOIN role_canonical r2 ON r2.id = e2.role_id
                        WHERE r2.level >= 3 AND e2.start_date >= pr.obs_start
                        GROUP BY pr.company_id, pr.person_id
                    )
                    SELECT c.id AS company_id, c.canonical_name, c.industry,
                           ROUND((PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY rc.days_to_l3) / 30.4375)::numeric, 1) AS value,
                           COUNT(*) AS sample_size
                    FROM reached rc
                    JOIN company c ON c.id = rc.company_id
                    WHERE (?::text IS NULL OR UPPER(c.industry) = ?)
                    GROUP BY c.id, c.canonical_name, c.industry
                    HAVING COUNT(*) >= ?
                    ORDER BY value ASC NULLS LAST, c.canonical_name ASC
                    LIMIT ?
                """;
                yield jdbcTemplate.queryForList(sql, normalizedIndustry, normalizedIndustry, K_ANONYMITY, clampedLimit);
            }
        };
    }

    public enum TopMetric {
        HEADCOUNT,
        BOOMERANG_RATE,
        MEDIAN_TENURE,
        FASTEST_PROMOTION
    }
}
