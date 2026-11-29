-- F2: Monthly Headcount
DROP MATERIALIZED VIEW IF EXISTS mv_monthly_headcount CASCADE;
DROP MATERIALIZED VIEW IF EXISTS mv_monthly_hires_exits CASCADE;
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
    COUNT(DISTINCT e.person_id) AS headcount
FROM company_months cm
         LEFT JOIN employment e ON e.company_id = cm.company_id
    AND e.start_date <= (cm.month_start + interval '1 month' - interval '1 day')::date
    AND (e.end_date IS NULL OR e.end_date > (cm.month_start + interval '1 month' - interval '1 day')::date)
GROUP BY cm.company_id, cm.month_start;

CREATE UNIQUE INDEX idx_mv_headcount ON mv_monthly_headcount (company_id, month_start);

-- F2: Monthly Hires, Rehires, and Exits
CREATE MATERIALIZED VIEW mv_monthly_hires_exits AS
WITH month_activity AS (
    SELECT
        e.company_id,
        DATE_TRUNC('month', e.start_date)::date AS month_start,
        CASE
            WHEN EXISTS (
                SELECT 1 FROM employment e2
                WHERE e2.person_id = e.person_id
                  AND e2.company_id = e.company_id
                  AND e2.start_date < e.start_date
            ) THEN 'rehire'
            ELSE 'hire'
        END AS hire_type,
        1 AS count
    FROM employment e
    WHERE e.start_date IS NOT NULL

    UNION ALL

    SELECT
        e.company_id,
        DATE_TRUNC('month', e.end_date)::date AS month_start,
        'exit' AS hire_type,
        1 AS count
    FROM employment e
    WHERE e.end_date IS NOT NULL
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