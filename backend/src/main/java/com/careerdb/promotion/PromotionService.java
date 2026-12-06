package com.careerdb.promotion;

import com.careerdb.common.KaplanMeierCalculator;
import com.careerdb.common.KaplanMeierCalculator.DurationEvent;
import com.careerdb.common.KaplanMeierCalculator.KaplanMeierResult;
import com.careerdb.company.CompanyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * F7 Promotion Speed Benchmark using Kaplan-Meier survival analysis (Spec 8.6).
 */
@Service
public class PromotionService {

    private static final int K_ANONYMITY = 5;
    private static final LocalDate OBSERVATION_END = LocalDate.of(2026, 10, 31);
    private static final String CAVEAT =
            "Leaving the company is treated as right-censoring, which assumes exit is independent of promotion chances.";

    private final JdbcTemplate jdbcTemplate;
    private final CompanyRepository companyRepository;

    public PromotionService(JdbcTemplate jdbcTemplate, CompanyRepository companyRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.companyRepository = companyRepository;
    }

    public PromotionBenchmarkResponse getPromotionBenchmark(UUID companyId, int fromLevel, int toLevel) {
        if (fromLevel < 1 || toLevel > 5 || fromLevel >= toLevel) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Levels must satisfy 1 <= fromLevel < toLevel <= 5"
            );
        }
        if (!companyRepository.existsById(companyId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Company not found: " + companyId);
        }

        String sql = """
            WITH cohort AS (
                SELECT
                    e.person_id,
                    MIN(e.start_date) AS obs_start
                FROM employment e
                JOIN person p ON p.id = e.person_id
                JOIN role_canonical r ON r.id = e.role_id
                WHERE e.company_id = ?
                  AND p.deleted_at IS NULL
                  AND r.level = ?
                GROUP BY e.person_id
            ),
            outcomes AS (
                SELECT
                    c.person_id,
                    c.obs_start,
                    MIN(CASE WHEN r.level >= ? AND e.start_date >= c.obs_start THEN e.start_date END) AS event_date,
                    BOOL_OR(e.end_date IS NULL AND e.start_date >= c.obs_start) AS has_open_stint,
                    MAX(CASE WHEN e.start_date >= c.obs_start THEN e.end_date END) AS last_end_date
                FROM cohort c
                JOIN employment e ON e.person_id = c.person_id AND e.company_id = ?
                JOIN role_canonical r ON r.id = e.role_id
                GROUP BY c.person_id, c.obs_start
            )
            SELECT obs_start, event_date, has_open_stint, last_end_date
            FROM outcomes
        """;

        List<DurationEvent> events = jdbcTemplate.query(sql, (rs, rowNum) -> {
            LocalDate obsStart = rs.getDate("obs_start").toLocalDate();
            java.sql.Date eventSql = rs.getDate("event_date");
            if (eventSql != null) {
                long days = Math.max(0L, ChronoUnit.DAYS.between(obsStart, eventSql.toLocalDate()));
                return new DurationEvent(days, true);
            }
            boolean hasOpenStint = rs.getBoolean("has_open_stint");
            java.sql.Date lastEndSql = rs.getDate("last_end_date");
            LocalDate censorDate = (hasOpenStint || lastEndSql == null)
                    ? OBSERVATION_END
                    : lastEndSql.toLocalDate();
            long days = Math.max(0L, ChronoUnit.DAYS.between(obsStart, censorDate));
            return new DurationEvent(days, false);
        }, companyId, fromLevel, toLevel, companyId);

        int sampleSize = events.size();
        if (sampleSize < K_ANONYMITY) {
            return new PromotionBenchmarkResponse(
                    companyId, fromLevel, toLevel, sampleSize, 0, true,
                    null, null, null, null, List.of(), CAVEAT
            );
        }

        KaplanMeierResult km = KaplanMeierCalculator.compute(events);
        List<CurvePoint> curve = downsampleCurve(km.curve(), 80);

        return new PromotionBenchmarkResponse(
                companyId,
                fromLevel,
                toLevel,
                km.sampleSize(),
                km.eventCount(),
                false,
                km.medianDays(),
                toMonths(km.medianDays()),
                toMonths(km.q25Days()),
                toMonths(km.q75Days()),
                curve,
                CAVEAT
        );
    }

    private Double toMonths(Double days) {
        if (days == null) return null;
        return Math.round((days / 30.4375) * 10.0) / 10.0;
    }

    private List<CurvePoint> downsampleCurve(List<KaplanMeierCalculator.SurvivalPoint> points, int maxPoints) {
        if (points.size() <= maxPoints) {
            return points.stream()
                    .map(p -> new CurvePoint(Math.round((p.days() / 30.4375) * 10.0) / 10.0, p.survivalProbability(), p.atRisk()))
                    .toList();
        }
        int step = Math.max(1, points.size() / maxPoints);
        List<CurvePoint> sampled = new java.util.ArrayList<>();
        for (int i = 0; i < points.size(); i += step) {
            KaplanMeierCalculator.SurvivalPoint p = points.get(i);
            sampled.add(new CurvePoint(Math.round((p.days() / 30.4375) * 10.0) / 10.0, p.survivalProbability(), p.atRisk()));
        }
        KaplanMeierCalculator.SurvivalPoint last = points.get(points.size() - 1);
        double lastMonths = Math.round((last.days() / 30.4375) * 10.0) / 10.0;
        if (sampled.get(sampled.size() - 1).months() != lastMonths) {
            sampled.add(new CurvePoint(lastMonths, last.survivalProbability(), last.atRisk()));
        }
        return sampled;
    }

    public record CurvePoint(double months, double survivalProbability, int atRisk) {}

    public record PromotionBenchmarkResponse(
            UUID companyId,
            int fromLevel,
            int toLevel,
            int sampleSize,
            int eventCount,
            boolean suppressed,
            Double medianDays,
            Double medianMonths,
            Double q25Months,
            Double q75Months,
            List<CurvePoint> survivalCurve,
            String caveat
    ) {}
}
