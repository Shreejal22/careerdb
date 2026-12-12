-- Job boards captured by the browser extension / Gmail fallback (Indian platforms)
INSERT INTO job_source (name, base_url, category) VALUES
    ('Internshala', 'https://internshala.com', 'JOB_BOARD'),
    ('Unstop', 'https://unstop.com', 'JOB_BOARD'),
    ('Instahyre', 'https://www.instahyre.com', 'JOB_BOARD'),
    ('Cutshort', 'https://cutshort.io', 'JOB_BOARD'),
    ('Foundit', 'https://www.foundit.in', 'JOB_BOARD')
ON CONFLICT (name) DO NOTHING;
