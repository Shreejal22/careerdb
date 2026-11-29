DROP INDEX IF EXISTS idx_company_normalized_synthetic;
CREATE UNIQUE INDEX idx_company_normalized_synthetic ON company (normalized_name) WHERE is_synthetic;
