DROP MATERIALIZED VIEW IF EXISTS mv_role_transitions CASCADE;

CREATE MATERIALIZED VIEW mv_role_transitions AS
WITH role_history AS (
    SELECT
        e.person_id,
        e.role_id,
        e.start_date,
        -- Get the next role ID and next start date
        LEAD(e.role_id) OVER (PARTITION BY e.person_id ORDER BY e.start_date) AS next_role_id,
        LEAD(e.start_date) OVER (PARTITION BY e.person_id ORDER BY e.start_date) AS next_start_date
    FROM employment e
),
valid_transitions AS (
    SELECT
        role_id AS from_role_id,
        next_role_id AS to_role_id
    FROM role_history
    WHERE next_role_id IS NOT NULL
      -- Ensure the transition happened within 3 years (promotions/job changes)
      AND next_start_date <= start_date + INTERVAL '3 years'
      AND role_id != next_role_id
)
SELECT
    from_role_id,
    to_role_id,
    COUNT(*) AS transition_count
FROM valid_transitions
GROUP BY from_role_id, to_role_id;

CREATE UNIQUE INDEX idx_mv_role_transitions ON mv_role_transitions (from_role_id, to_role_id);
