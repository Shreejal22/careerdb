-- Create the company stint layer
DROP MATERIALIZED VIEW IF EXISTS mv_company_stint CASCADE;

CREATE MATERIALIZED VIEW mv_company_stint AS
WITH ordered_employments AS (
    SELECT
        id,
        person_id,
        company_id,
        role_id,
        start_date,
        end_date,
        LAG(end_date) OVER (PARTITION BY person_id ORDER BY start_date, id) AS prev_end_date,
        LAG(company_id) OVER (PARTITION BY person_id ORDER BY start_date, id) AS prev_company_id
    FROM employment
    WHERE person_id NOT IN (SELECT id FROM person WHERE deleted_at IS NOT NULL)
),
island_flags AS (
    SELECT
        *,
        CASE
            -- If same company and start date is exactly the day after previous end date, it's a continuous stint
            WHEN prev_company_id = company_id AND start_date = prev_end_date + 1 THEN 0
            ELSE 1
        END AS new_island
    FROM ordered_employments
),
islands AS (
    SELECT
        *,
        SUM(new_island) OVER (PARTITION BY person_id ORDER BY start_date, id) AS island_id
    FROM island_flags
)
SELECT
    gen_random_uuid() AS stint_id,
    person_id,
    company_id,
    MIN(start_date) AS start_date,
    CASE
        WHEN bool_or(end_date IS NULL) THEN NULL
        ELSE MAX(end_date)
        END AS end_date,
    (array_agg(role_id ORDER BY start_date ASC))[1] AS first_role_id,
    (array_agg(role_id ORDER BY start_date DESC))[1] AS last_role_id
FROM islands
GROUP BY person_id, company_id, island_id;

CREATE UNIQUE INDEX idx_mv_stint_id ON mv_company_stint (stint_id);
CREATE INDEX idx_mv_stint_company_start ON mv_company_stint (company_id, start_date);
CREATE INDEX idx_mv_stint_company_end ON mv_company_stint (company_id, end_date);
CREATE INDEX idx_mv_stint_person_start ON mv_company_stint (person_id, start_date);