-- Complete F10 schema: ACKNOWLEDGED status, company_category, share_opt_in, job_source.category,
-- and opt-in company response/ghosting materialized view.

ALTER TABLE job_source
    ADD COLUMN IF NOT EXISTS category VARCHAR(50) DEFAULT 'JOB_BOARD';

UPDATE job_source SET category = 'DIRECT' WHERE name = 'Direct';
UPDATE job_source SET category = 'STARTUP' WHERE name = 'Wellfound';

-- Allow ACKNOWLEDGED in status constraints (automatic receipt; does not count as response per Spec 8.8)
ALTER TABLE job_application DROP CONSTRAINT IF EXISTS job_application_status_check;
ALTER TABLE job_application
    ADD CONSTRAINT job_application_status_check
    CHECK (status IN ('APPLIED', 'ACKNOWLEDGED', 'REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED', 'NO_RESPONSE'));

ALTER TABLE application_status_history DROP CONSTRAINT IF EXISTS application_status_history_from_status_check;
ALTER TABLE application_status_history
    ADD CONSTRAINT application_status_history_from_status_check
    CHECK (from_status IS NULL OR from_status IN ('APPLIED', 'ACKNOWLEDGED', 'REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED', 'NO_RESPONSE'));

ALTER TABLE application_status_history DROP CONSTRAINT IF EXISTS application_status_history_to_status_check;
ALTER TABLE application_status_history
    ADD CONSTRAINT application_status_history_to_status_check
    CHECK (to_status IN ('APPLIED', 'ACKNOWLEDGED', 'REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED', 'NO_RESPONSE'));

ALTER TABLE job_application
    ADD COLUMN IF NOT EXISTS company_category VARCHAR(50) NOT NULL DEFAULT 'OTHER',
    ADD COLUMN IF NOT EXISTS share_opt_in BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE job_source_click DROP CONSTRAINT IF EXISTS job_source_click_application_id_fkey;
ALTER TABLE job_source_click
    ADD CONSTRAINT job_source_click_application_id_fkey
    FOREIGN KEY (application_id) REFERENCES job_application(id) ON DELETE SET NULL;

-- Opt-in anonymised company response & ghosting stats (Spec 6.2 & 8.10)
DROP MATERIALIZED VIEW IF EXISTS mv_company_response_stats CASCADE;
CREATE MATERIALIZED VIEW mv_company_response_stats AS
SELECT
    ja.company_id,
    COUNT(DISTINCT CASE WHEN ja.applied_date <= CURRENT_DATE - INTERVAL '30 days' THEN ja.id END) AS eligible_applications,
    COUNT(DISTINCT CASE
        WHEN ja.applied_date <= CURRENT_DATE - INTERVAL '30 days'
         AND EXISTS (
             SELECT 1 FROM application_status_history ash
             WHERE ash.application_id = ja.id
               AND ash.to_status IN ('REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED')
         )
        THEN ja.id
    END) AS responses,
    COUNT(DISTINCT ja.user_id) AS contributing_users
FROM job_application ja
WHERE ja.share_opt_in = TRUE
GROUP BY ja.company_id;

CREATE UNIQUE INDEX idx_mv_company_response_stats ON mv_company_response_stats (company_id);
