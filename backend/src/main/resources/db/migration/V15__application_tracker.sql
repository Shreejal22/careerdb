-- 1. Job Source (Lookup table)
CREATE TABLE job_source (
                            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                            name VARCHAR(100) NOT NULL UNIQUE,
                            base_url VARCHAR(255) NOT NULL,
                            active BOOLEAN DEFAULT TRUE,
                            created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

-- Seed the job sources (You can change these later)
INSERT INTO job_source (name, base_url) VALUES
                                            ('LinkedIn', 'https://www.linkedin.com/jobs'),
                                            ('Wellfound', 'https://wellfound.com/jobs'),
                                            ('Naukri', 'https://www.naukri.com'),
                                            ('Indeed', 'https://www.indeed.com'),
                                            ('Direct', 'https://company-website.com/careers');

-- 2. Resume Version (Lookup table)
CREATE TABLE resume_version (
                                id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
                                label VARCHAR(100) NOT NULL,
                                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                                UNIQUE(user_id, label)
);

-- 3. Job Application (Main table)
CREATE TABLE job_application (
                                 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                 user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
                                 company_id UUID NOT NULL REFERENCES company(id),
                                 role_id UUID NOT NULL REFERENCES role_canonical(id),
                                 source_id UUID NOT NULL REFERENCES job_source(id),
                                 resume_version_id UUID REFERENCES resume_version(id), -- Optional
                                 applied_date DATE NOT NULL,
                                 status VARCHAR(50) NOT NULL DEFAULT 'APPLIED' CHECK (status IN ('APPLIED', 'REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED', 'NO_RESPONSE')),
                                 notes TEXT,
                                 created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                                 updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,

    -- Dedupe: One application per user/company/role/date
                                 CONSTRAINT unique_user_application UNIQUE (user_id, company_id, role_id, applied_date)
);

CREATE INDEX idx_job_app_user ON job_application(user_id);
CREATE INDEX idx_job_app_user_date ON job_application(user_id, applied_date);
CREATE INDEX idx_job_app_source ON job_application(source_id);
CREATE INDEX idx_job_app_resume ON job_application(resume_version_id);

-- 4. Application Status History (For metrics)
CREATE TABLE application_status_history (
                                            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                            application_id UUID NOT NULL REFERENCES job_application(id) ON DELETE CASCADE,
                                            from_status VARCHAR(50) CHECK (from_status IS NULL OR from_status IN ('APPLIED', 'REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED', 'NO_RESPONSE')),
                                            to_status VARCHAR(50) NOT NULL CHECK (to_status IN ('APPLIED', 'REPLIED', 'INTERVIEWING', 'REJECTED', 'OFFERED', 'NO_RESPONSE')),
                                            changed_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                                            origin VARCHAR(20) NOT NULL CHECK (origin IN ('MANUAL', 'EXTENSION', 'EMAIL', 'SYSTEM'))
);

CREATE INDEX idx_status_history_app ON application_status_history(application_id);

-- 5. Job Source Click (For click-through tracking)
CREATE TABLE job_source_click (
                                  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
                                  source_id UUID NOT NULL REFERENCES job_source(id),
                                  clicked_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                                  resolved_at TIMESTAMP WITH TIME ZONE,
                                  outcome VARCHAR(20) CHECK (outcome IN ('APPLIED', 'NOT_APPLIED', 'DISMISSED')),
                                  application_id UUID REFERENCES job_application(id)
);

CREATE INDEX idx_source_click_user ON job_source_click(user_id, resolved_at);