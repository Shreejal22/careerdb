package com.careerdb.application;

import com.careerdb.application.dto.FunnelDto;
import com.careerdb.application.dto.KaplanMeierPointDto;
import com.careerdb.application.dto.SourceMetricDto;
import com.careerdb.common.KaplanMeierCalculator;
import com.careerdb.common.KaplanMeierCalculator.DurationEvent;
import com.careerdb.common.KaplanMeierCalculator.KaplanMeierResult;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Date;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class ApplicationMetricsService {

    private static final int DEFAULT_RESPONSE_WINDOW_DAYS = 30;
    private static final int DEFAULT_MIN_SAMPLE = 30;
    private static final int MIN_OPT_IN_USERS = 5;
    private static final double Z_95 = 1.96;

    private final JdbcTemplate jdbcTemplate;

    public ApplicationMetricsService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<SourceMetricDto> getSourceMetrics(UUID userId) {
        return getGroupedMetrics(userId, "site", LocalDate.now(), DEFAULT_RESPONSE_WINDOW_DAYS, DEFAULT_MIN_SAMPLE);
    }

    public List<SourceMetricDto> getSourceMetrics(UUID userId, LocalDate evaluationDate, int windowDays, int minSample) {
        return getGroupedMetrics(userId, "site", evaluationDate, windowDays, minSample);
    }

    /**
     * Spec 8.8: Response rate grouped by site, company category, or resume version
     * with W-day eligibility rule and 95% Wilson interval.
     */
    public List<SourceMetricDto> getGroupedMetrics(
            UUID userId,
            String groupBy,
            LocalDate evaluationDate,
            int windowDays,
            int minSample
    ) {
        String normalizedGroup = groupBy == null ? "site" : groupBy.trim().toLowerCase(Locale.ROOT);
        String groupExpr;
        String joinClause;
        switch (normalizedGroup) {
            case "site" -> {
                groupExpr = "js.name";
                joinClause = "JOIN job_source js ON js.id = ja.source_id";
            }
            case "category" -> {
                groupExpr = "ja.company_category";
                joinClause = "";
            }
            case "resume" -> {
                groupExpr = "COALESCE(rv.label, 'No Resume Tagged')";
                joinClause = "LEFT JOIN resume_version rv ON rv.id = ja.resume_version_id";
            }
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported groupBy: " + groupBy + ". Expected 'site', 'category', or 'resume'."
            );
        }

        LocalDate cutoffDate = evaluationDate.minusDays(Math.max(0, windowDays));
        Date cutoffSql = Date.valueOf(cutoffDate);

        String sql = """
            SELECT
                %s AS group_name,
                COUNT(DISTINCT ja.id) AS total_applications,
                COUNT(DISTINCT CASE WHEN ja.applied_date <= ? THEN ja.id END) AS eligible_applications,
                COUNT(DISTINCT CASE
                    WHEN ja.applied_date <= ?
                     AND EXISTS (
                         SELECT 1 FROM application_status_history ash
                         WHERE ash.application_id = ja.id
                           AND ash.to_status IN ('REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED')
                     )
                    THEN ja.id
                END) AS responses
            FROM job_application ja
            %s
            WHERE ja.user_id = ?
            GROUP BY %s
            ORDER BY group_name ASC
        """.formatted(groupExpr, joinClause, groupExpr);

        return jdbcTemplate.query(sql, (rs, rowNum) -> buildMetricDto(
                rs.getString("group_name"),
                rs.getInt("total_applications"),
                rs.getInt("eligible_applications"),
                rs.getInt("responses"),
                minSample
        ), cutoffSql, cutoffSql, userId);
    }

    public FunnelDto getFunnel(UUID userId) {
        String sql = """
            SELECT
                COUNT(DISTINCT ja.id) AS applied,
                COUNT(DISTINCT CASE WHEN ash.to_status = 'REPLIED' THEN ja.id END) AS replied,
                COUNT(DISTINCT CASE WHEN ash.to_status = 'INTERVIEWING' THEN ja.id END) AS interviewing,
                COUNT(DISTINCT CASE WHEN ash.to_status = 'OFFERED' THEN ja.id END) AS offered
            FROM job_application ja
            LEFT JOIN application_status_history ash ON ash.application_id = ja.id
            WHERE ja.user_id = ?
        """;

        return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> new FunnelDto(
                rs.getInt("applied"),
                rs.getInt("replied"),
                rs.getInt("interviewing"),
                rs.getInt("offered")
        ), userId);
    }

    public List<KaplanMeierPointDto> getKaplanMeier(UUID userId) {
        return getResponseTimeSummary(userId, LocalDate.now()).curve();
    }

    public ResponseTimeSummary getResponseTimeSummary(UUID userId, LocalDate evaluationDate) {
        String sql = """
            SELECT
                ja.applied_date,
                MIN(ash.changed_at::date) AS first_response_date
            FROM job_application ja
            LEFT JOIN application_status_history ash ON ash.application_id = ja.id
                AND ash.to_status IN ('REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED')
            WHERE ja.user_id = ?
            GROUP BY ja.id, ja.applied_date
        """;

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, userId);
        List<DurationEvent> events = new ArrayList<>();

        for (Map<String, Object> row : rows) {
            LocalDate applied = ((Date) row.get("applied_date")).toLocalDate();
            Date responseDateSql = (Date) row.get("first_response_date");

            if (responseDateSql != null) {
                long days = Math.max(0L, ChronoUnit.DAYS.between(applied, responseDateSql.toLocalDate()));
                events.add(new DurationEvent(days, true));
            } else {
                long days = Math.max(0L, ChronoUnit.DAYS.between(applied, evaluationDate));
                events.add(new DurationEvent(days, false));
            }
        }

        KaplanMeierResult result = KaplanMeierCalculator.compute(events);
        List<KaplanMeierPointDto> curve = result.curve().stream()
                .map(p -> new KaplanMeierPointDto((int) p.days(), p.survivalProbability()))
                .toList();

        return new ResponseTimeSummary(result.sampleSize(), result.eventCount(), result.medianDays(), curve);
    }

    /**
     * Spec 8.10: Opt-in company-level response and ghosting rate, suppressed unless
     * at least 5 distinct users contributed and at least 30 eligible applications exist.
     */
    public CompanyResponseStatsDto getCompanyOptInStats(UUID companyId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT eligible_applications, responses, contributing_users
                FROM mv_company_response_stats
                WHERE company_id = ?
                """,
                companyId
        );
        if (rows.isEmpty()) {
            return new CompanyResponseStatsDto(companyId, 0, 0, 0, null, null, true);
        }

        int eligible = ((Number) rows.get(0).get("eligible_applications")).intValue();
        int responses = ((Number) rows.get(0).get("responses")).intValue();
        int users = ((Number) rows.get(0).get("contributing_users")).intValue();

        if (users < MIN_OPT_IN_USERS || eligible < DEFAULT_MIN_SAMPLE) {
            return new CompanyResponseStatsDto(companyId, eligible, responses, users, null, null, true);
        }

        double responseRate = round2(((double) responses / eligible) * 100.0);
        double ghostingRate = round2(100.0 - responseRate);
        return new CompanyResponseStatsDto(companyId, eligible, responses, users, responseRate, ghostingRate, false);
    }

    private SourceMetricDto buildMetricDto(String name, int total, int eligible, int responded, int minSample) {
        boolean notEnoughData = eligible < minSample;
        if (eligible == 0) {
            return new SourceMetricDto(name, total, 0, 0, 0.0, 0.0, 0.0, true);
        }

        double p = (double) responded / eligible;
        double z2 = Z_95 * Z_95;
        double denom = 1.0 + z2 / eligible;
        double centre = (p + z2 / (2.0 * eligible)) / denom;
        double spread = Z_95 * Math.sqrt((p * (1.0 - p) / eligible) + (z2 / (4.0 * eligible * eligible))) / denom;

        return new SourceMetricDto(
                name,
                total,
                eligible,
                responded,
                round2(p * 100.0),
                round2(Math.max(0.0, (centre - spread) * 100.0)),
                round2(Math.min(100.0, (centre + spread) * 100.0)),
                notEnoughData
        );
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public record ResponseTimeSummary(
            int sampleSize,
            int eventCount,
            Double medianDays,
            List<KaplanMeierPointDto> curve
    ) {}

    public record CompanyResponseStatsDto(
            UUID companyId,
            int eligibleApplications,
            int responses,
            int contributingUsers,
            Double responseRate,
            Double ghostingRate,
            boolean suppressed
    ) {}
}