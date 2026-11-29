-- F3: Alumni Flow (where do people go after leaving?)
DROP MATERIALIZED VIEW IF EXISTS mv_company_transitions CASCADE;
CREATE MATERIALIZED VIEW mv_company_transitions AS
WITH exits AS (
    SELECT 
        e1.person_id,
        e1.company_id AS from_company_id,
        e1.end_date,
        -- Find the next job start date within 12 months
        (SELECT MIN(e2.start_date) 
         FROM employment e2 
         WHERE e2.person_id = e1.person_id 
           AND e2.start_date > e1.end_date 
           AND e2.start_date <= e1.end_date + INTERVAL '12 months'
        ) AS next_start_date
    FROM employment e1
    WHERE e1.end_date IS NOT NULL
),
next_jobs AS (
    SELECT 
        x.person_id,
        x.from_company_id,
        e3.company_id AS to_company_id
    FROM exits x
    JOIN employment e3 ON e3.person_id = x.person_id 
        AND e3.start_date = x.next_start_date
    WHERE e3.company_id != x.from_company_id
)
SELECT 
    from_company_id,
    to_company_id,
    COUNT(*) AS transitions
FROM next_jobs
GROUP BY from_company_id, to_company_id;

CREATE UNIQUE INDEX idx_mv_transitions ON mv_company_transitions (from_company_id, to_company_id);


-- F4: Tenure & Boomerang
DROP MATERIALIZED VIEW IF EXISTS mv_tenure_boomerang CASCADE;
CREATE MATERIALIZED VIEW mv_tenure_boomerang AS
WITH completed_stints AS (
    SELECT 
        company_id,
        (end_date - start_date) AS days_employed
    FROM employment
    WHERE end_date IS NOT NULL
),
tenure_stats AS (
    SELECT 
        company_id,
        COUNT(*) AS completed_stints,
        AVG(days_employed) AS mean_days,
        PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY days_employed) AS median_days
    FROM completed_stints
    GROUP BY company_id
),
leavers AS (
    SELECT 
        company_id,
        COUNT(DISTINCT person_id) AS leavers
    FROM employment
    WHERE end_date IS NOT NULL
    GROUP BY company_id
),
returners AS (
    SELECT 
        e1.company_id,
        COUNT(DISTINCT e1.person_id) AS returners
    FROM employment e1
    WHERE e1.end_date IS NOT NULL
      AND EXISTS (
          SELECT 1 FROM employment e2
          WHERE e2.person_id = e1.person_id 
            AND e2.company_id = e1.company_id
            AND e2.start_date > e1.end_date
      )
    GROUP BY e1.company_id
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