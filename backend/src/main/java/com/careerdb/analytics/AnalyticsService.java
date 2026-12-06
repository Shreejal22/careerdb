package com.careerdb.analytics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class AnalyticsService {

    private static final int K_ANONYMITY = 5;

    private final JdbcTemplate jdbcTemplate;

    public AnalyticsService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> getHeadcount(UUID companyId) {
        // Format date to YYYY-MM to fix timezone bug; suppress counts below k=5
        String sql = """
            SELECT
                TO_CHAR(month_start, 'YYYY-MM') AS month,
                CASE WHEN headcount < ? THEN NULL ELSE headcount END AS headcount,
                (headcount < ?) AS suppressed
            FROM mv_monthly_headcount
            WHERE company_id = ?
            ORDER BY month_start
        """;
        return jdbcTemplate.queryForList(sql, K_ANONYMITY, K_ANONYMITY, companyId);
    }

    public List<Map<String, Object>> getHiresExits(UUID companyId) {
        String sql = """
            SELECT
                TO_CHAR(he.month_start, 'YYYY-MM') AS month,
                CASE WHEN COALESCE(mh.headcount, 0) < ? THEN NULL ELSE he.hires END AS hires,
                CASE WHEN COALESCE(mh.headcount, 0) < ? THEN NULL ELSE he.rehires END AS rehires,
                CASE WHEN COALESCE(mh.headcount, 0) < ? THEN NULL ELSE he.exits END AS exits,
                (COALESCE(mh.headcount, 0) < ?) AS suppressed
            FROM mv_monthly_hires_exits he
            LEFT JOIN mv_monthly_headcount mh
                ON mh.company_id = he.company_id AND mh.month_start = he.month_start
            WHERE he.company_id = ?
            ORDER BY he.month_start
        """;
        return jdbcTemplate.queryForList(sql, K_ANONYMITY, K_ANONYMITY, K_ANONYMITY, K_ANONYMITY, companyId);
    }

    public List<Map<String, Object>> getAlumniFlow(UUID companyId) {
        String sql = """
            SELECT c.canonical_name AS destination_name, t.transitions
            FROM mv_company_transitions t
            JOIN company c ON c.id = t.to_company_id
            WHERE t.from_company_id = ?
              AND t.transitions >= ?
            ORDER BY t.transitions DESC LIMIT 10
        """;
        return jdbcTemplate.queryForList(sql, companyId, K_ANONYMITY);
    }

    public Map<String, Object> getTenureAndBoomerang(UUID companyId) {
        // 1. Fetch stints for Kaplan-Meier
        String stintSql = "SELECT start_date, end_date FROM mv_company_stint WHERE company_id = ?";
        List<Map<String, Object>> stints = jdbcTemplate.queryForList(stintSql, companyId);

        // 2. Convert to durations and censor flags
        LocalDate observationEnd = LocalDate.of(2026, 10, 31);
        List<DurationEvent> events = new ArrayList<>();

        for (Map<String, Object> row : stints) {
            LocalDate start = ((java.sql.Date) row.get("start_date")).toLocalDate();
            java.sql.Date endSqlDate = (java.sql.Date) row.get("end_date");

            if (endSqlDate != null) {
                LocalDate end = endSqlDate.toLocalDate();
                long days = ChronoUnit.DAYS.between(start, end);
                events.add(new DurationEvent(days, true)); // Event occurred
            } else {
                long days = ChronoUnit.DAYS.between(start, observationEnd);
                events.add(new DurationEvent(days, false)); // Censored
            }
        }

        // 3. Calculate Kaplan-Meier median (null if not enough data or survival > 0.5)
        Double kmMedianDays = events.size() >= K_ANONYMITY ? calculateKaplanMeierMedian(events) : null;

        // 4. Fetch boomerang stats from the view. Use queryForList to avoid exception if empty.
        String sql = "SELECT completed_stints, mean_days, median_days, leavers, returners, boomerang_rate FROM mv_tenure_boomerang WHERE company_id = ?";
        List<Map<String, Object>> boomerangResults = jdbcTemplate.queryForList(sql, companyId);

        Map<String, Object> result = new HashMap<>();
        if (boomerangResults.isEmpty()) {
            result.put("completed_stints", 0);
            result.put("mean_days", null);
            result.put("median_days", null);
            result.put("leavers", 0);
            result.put("returners", 0);
            result.put("boomerang_rate", null);
        } else {
            result.putAll(boomerangResults.get(0));
        }

        // Enforce k-anonymity (k = 5) on tenure and boomerang metrics
        int sampleSize = events.size();
        boolean tenureSuppressed = sampleSize < K_ANONYMITY;
        long leaversCount = result.get("leavers") instanceof Number n ? n.longValue() : 0L;
        boolean boomerangSuppressed = leaversCount < K_ANONYMITY;

        if (tenureSuppressed) {
            result.put("completed_stints", null);
            result.put("mean_days", null);
            result.put("median_days", null);
        }
        if (boomerangSuppressed) {
            result.put("leavers", null);
            result.put("returners", null);
            result.put("boomerang_rate", null);
        }

        result.put("kaplan_meier_median_days", kmMedianDays);
        result.put("sample_size", sampleSize);
        result.put("tenure_suppressed", tenureSuppressed);
        result.put("boomerang_suppressed", boomerangSuppressed);

        return result;
    }

    private Double calculateKaplanMeierMedian(List<DurationEvent> events) {
        if (events.isEmpty()) return null;

        events.sort(Comparator.comparingLong(DurationEvent::days));
        int n = events.size();
        double survivalProb = 1.0;
        int atRisk = n;

        for (int i = 0; i < n; i++) {
            DurationEvent current = events.get(i);
            int eventsAtTime = 0;
            int censoredAtTime = 0;
            int j = i;
            while (j < n && events.get(j).days() == current.days()) {
                if (events.get(j).isEvent()) {
                    eventsAtTime++;
                } else {
                    censoredAtTime++;
                }
                j++;
            }

            if (eventsAtTime > 0) {
                survivalProb *= (1.0 - ((double) eventsAtTime / atRisk));
            }

            if (survivalProb <= 0.5) {
                return (double) current.days();
            }

            atRisk -= (eventsAtTime + censoredAtTime);
            i = j - 1;
        }
        return null;
    }

    private record DurationEvent(long days, boolean isEvent) {}
}