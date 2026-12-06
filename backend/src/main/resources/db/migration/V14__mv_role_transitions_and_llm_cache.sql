-- Rebuild mv_role_transitions to match Spec 6.2 (from_role_id, to_role_id, industry, n)
-- and exclude soft-deleted persons.
DROP MATERIALIZED VIEW IF EXISTS mv_role_transitions CASCADE;

CREATE MATERIALIZED VIEW mv_role_transitions AS
WITH role_history AS (
    SELECT
        e.person_id,
        e.role_id,
        e.start_date,
        c.industry,
        LEAD(e.role_id) OVER (PARTITION BY e.person_id ORDER BY e.start_date, e.id) AS next_role_id
    FROM employment e
    JOIN person p ON p.id = e.person_id
    LEFT JOIN company c ON c.id = e.company_id
    WHERE p.deleted_at IS NULL
      AND e.role_id IS NOT NULL
),
valid_transitions AS (
    SELECT
        role_id AS from_role_id,
        next_role_id AS to_role_id,
        COALESCE(industry, 'UNKNOWN') AS industry
    FROM role_history
    WHERE next_role_id IS NOT NULL
      AND role_id != next_role_id
)
SELECT
    from_role_id,
    to_role_id,
    industry,
    COUNT(*) AS n
FROM valid_transitions
GROUP BY from_role_id, to_role_id, industry;

CREATE UNIQUE INDEX idx_mv_role_transitions
    ON mv_role_transitions (from_role_id, to_role_id, industry);

-- Trigram index on canonical role names for typo-tolerant role search (F1)
CREATE INDEX IF NOT EXISTS idx_role_name_trgm
    ON role_canonical USING GIN (LOWER(name) gin_trgm_ops);

-- LLM response cache (Spec 6.1)
CREATE TABLE IF NOT EXISTS llm_cache (
    cache_key VARCHAR(128) PRIMARY KEY,
    response_json JSONB NOT NULL,
    model VARCHAR(100),
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
