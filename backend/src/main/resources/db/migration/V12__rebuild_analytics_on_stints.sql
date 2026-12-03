-- 1. Headcount
DROP MATERIALIZED VIEW IF EXISTS mv_monthly_headcount CASCADE;
CREATE MATERIALIZED VIEW mv_monthly_headcount AS
WITH months AS (
    SELECT generate_series(
        '2015-01-01'::date,
        '2026-10-31'::date,
        '1 month'::interval
    )::date AS month_start
),
company_months AS (
    SELECT c.id AS company_id, m.month_start
    FROM company c
    CROSS JOIN months m
)
SELECT
    cm.company_id,
    cm.month_start,
    COUNT(DISTINCT s.person_id) AS headcount
FROM company_months cm
         LEFT JOIN mv_company_stint s ON s.company_id = cm.company_id
    AND s.start_date <= (cm.month_start + interval '1 month' - interval '1 day')::date
    AND (s.end_date IS NULL OR s.end_date > (cm.month_start + interval '1 month' - interval '1 day')::date)
GROUP BY cm.company_id, cm.month_start;
CREATE UNIQUE INDEX idx_mv_headcount ON mv_monthly_headcount (company_id, month_start);

-- 2. Hires, Rehires, and Exits
DROP MATERIALIZED VIEW IF EXISTS mv_monthly_hires_exits CASCADE;
CREATE MATERIALIZED VIEW mv_monthly_hires_exits AS
WITH month_activity AS (
    SELECT
        s.company_id,
        DATE_TRUNC('month', s.start_date)::date AS month_start,
        CASE
            WHEN EXISTS (
                SELECT 1 FROM mv_company_stint s2
                WHERE s2.person_id = s.person_id
                  AND s2.company_id = s.company_id
                  AND s2.start_date < s.start_date
            ) THEN 'rehire'
            ELSE 'hire'
        END AS hire_type,
        1 AS count
    FROM mv_company_stint s
    WHERE s.start_date IS NOT NULL

    UNION ALL

    SELECT
        s.company_id,
        DATE_TRUNC('month', s.end_date)::date AS month_start,
        'exit' AS hire_type,
        1 AS count
    FROM mv_company_stint s
    WHERE s.end_date IS NOT NULL
)
SELECT
    company_id,
    month_start,
    COALESCE(SUM(CASE WHEN hire_type = 'hire' THEN count ELSE 0 END), 0) AS hires,
    COALESCE(SUM(CASE WHEN hire_type = 'rehire' THEN count ELSE 0 END), 0) AS rehires,
    COALESCE(SUM(CASE WHEN hire_type = 'exit' THEN count ELSE 0 END), 0) AS exits
FROM month_activity
GROUP BY company_id, month_start;
CREATE UNIQUE INDEX idx_mv_hires_exits ON mv_monthly_hires_exits (company_id, month_start);

-- 3. Tenure & Boomerang
DROP MATERIALIZED VIEW IF EXISTS mv_tenure_boomerang CASCADE;
CREATE MATERIALIZED VIEW mv_tenure_boomerang AS
WITH completed_stints AS (
    SELECT company_id, (end_date - start_date) AS days_employed
    FROM mv_company_stint WHERE end_date IS NOT NULL
),
tenure_stats AS (
    SELECT
        company_id,
        COUNT(*) AS completed_stints,
        AVG(days_employed) AS mean_days,
        PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY days_employed) AS median_days
    FROM completed_stints GROUP BY company_id
),
leavers AS (
    SELECT company_id, COUNT(DISTINCT person_id) AS leavers
    FROM mv_company_stint WHERE end_date IS NOT NULL GROUP BY company_id
),
returners AS (
    SELECT s1.company_id, COUNT(DISTINCT s1.person_id) AS returners
    FROM mv_company_stint s1
    WHERE s1.end_date IS NOT NULL
      AND EXISTS (
          SELECT 1 FROM mv_company_stint s2
          WHERE s2.person_id = s1.person_id
            AND s2.company_id = s1.company_id
            AND s2.start_date > s1.end_date
      )
    GROUP BY s1.company_id
)
SELECT
    t.company_id,
    t.completed_stints,
    t.mean_days,
    t.median_days,
    COALESCE(l.leavers, 0) AS leavers,
    COALESCE(r.returners, 0) AS returners,
    CASE
        WHEN COALESCE(l.leavers, 0) = 0 THEN 0
        ELSE (r.returners::float / l.leavers::float) * 100
        END AS boomerang_rate
FROM tenure_stats t
         LEFT JOIN leavers l ON t.company_id = l.company_id
         LEFT JOIN returners r ON t.company_id = r.company_id;
CREATE UNIQUE INDEX idx_mv_tenure_boomerang ON mv_tenure_boomerang (company_id);

-- 4. Alumni Flow
DROP MATERIALIZED VIEW IF EXISTS mv_company_transitions CASCADE;
CREATE MATERIALIZED VIEW mv_company_transitions AS
WITH exits AS (
    SELECT
        s1.person_id,
        s1.company_id AS from_company_id,
        s1.end_date,
        (SELECT MIN(s2.start_date)
         FROM mv_company_stint s2
         WHERE s2.person_id = s1.person_id
           AND s2.start_date > s1.end_date
           AND s2.start_date <= s1.end_date + INTERVAL '12 months'
        ) AS next_start_date
    FROM mv_company_stint s1 WHERE s1.end_date IS NOT NULL
),
next_jobs AS (
    SELECT x.person_id, x.from_company_id, s3.company_id AS to_company_id
    FROM exits x
    JOIN mv_company_stint s3 ON s3.person_id = x.person_id AND s3.start_date = x.next_start_date
    WHERE s3.company_id != x.from_company_id
)
SELECT from_company_id, to_company_id, COUNT(*) AS transitions
FROM next_jobs GROUP BY from_company_id, to_company_id;
CREATE UNIQUE INDEX idx_mv_transitions ON mv_company_transitions (from_company_id, to_company_id);