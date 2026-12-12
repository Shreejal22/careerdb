package com.careerdb.application;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ApplicationService {

    private static final Set<String> VALID_STATUSES = Set.of(
            "APPLIED", "ACKNOWLEDGED", "REPLIED", "INTERVIEWING", "REJECTED", "OFFERED", "NO_RESPONSE"
    );

    private static final Set<String> VALID_CATEGORIES = Set.of(
            "AI", "PRODUCT", "IT_SERVICES", "FINTECH", "ECOMMERCE", "CONSULTING", "HARDWARE", "OTHER"
    );

    private static final Set<String> VALID_CLICK_OUTCOMES = Set.of(
            "APPLIED", "NOT_APPLIED", "DISMISSED"
    );

    private final JdbcTemplate jdbcTemplate;

    public ApplicationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public UUID createApplication(
            UUID userId,
            UUID companyId,
            UUID roleId,
            UUID sourceId,
            UUID resumeVersionId,
            LocalDate appliedDate,
            String notes
    ) {
        return createApplication(userId, companyId, roleId, sourceId, resumeVersionId, appliedDate, notes, "OTHER", false);
    }

    @Transactional
    public UUID createApplication(
            UUID userId,
            UUID companyId,
            UUID roleId,
            UUID sourceId,
            UUID resumeVersionId,
            LocalDate appliedDate,
            String notes,
            String companyCategory,
            boolean shareOptIn
    ) {
        return createApplication(
                userId, companyId, null, roleId, null, sourceId, resumeVersionId,
                appliedDate, notes, companyCategory, shareOptIn
        );
    }

    @Transactional
    public UUID createApplication(
            UUID userId,
            UUID companyId,
            String companyName,
            UUID roleId,
            String roleName,
            UUID sourceId,
            UUID resumeVersionId,
            LocalDate appliedDate,
            String notes,
            String companyCategory,
            boolean shareOptIn
    ) {
        return createApplication(
                userId, companyId, companyName, roleId, roleName, sourceId,
                resumeVersionId, appliedDate, notes, companyCategory, shareOptIn, "MANUAL"
        );
    }

    @Transactional
    public UUID createApplication(
            UUID userId,
            UUID companyId,
            String companyName,
            UUID roleId,
            String roleName,
            UUID sourceId,
            UUID resumeVersionId,
            LocalDate appliedDate,
            String notes,
            String companyCategory,
            boolean shareOptIn,
            String origin
    ) {
        String safeOrigin = Set.of("MANUAL", "EXTENSION", "EMAIL", "SYSTEM").contains(origin) ? origin : "MANUAL";
        String normalizedCategory = normalizeCategory(companyCategory);
        if (!exists("SELECT 1 FROM app_user WHERE id = ?", userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + userId);
        }
        UUID resolvedCompanyId = resolveCompanyId(companyId, companyName, normalizedCategory);
        UUID resolvedRoleId = resolveRoleId(roleId, roleName);
        validateSourceAndResume(userId, sourceId, resumeVersionId);

        String checkSql = """
            SELECT id FROM job_application
            WHERE user_id = ? AND company_id = ? AND role_id = ? AND applied_date = ?
        """;
        List<UUID> existing = jdbcTemplate.queryForList(
                checkSql, UUID.class, userId, resolvedCompanyId, resolvedRoleId, Date.valueOf(appliedDate));

        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        UUID appId = UUID.randomUUID();
        String insertApp = """
            INSERT INTO job_application (
                id, user_id, company_id, role_id, source_id, resume_version_id,
                applied_date, status, notes, company_category, share_opt_in
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, 'APPLIED', ?, ?, ?)
        """;
        jdbcTemplate.update(
                insertApp,
                appId, userId, resolvedCompanyId, resolvedRoleId, sourceId, resumeVersionId,
                Date.valueOf(appliedDate), notes, normalizedCategory, shareOptIn
        );

        String insertHistory = """
            INSERT INTO application_status_history (application_id, from_status, to_status, origin)
            VALUES (?, NULL, 'APPLIED', ?)
        """;
        jdbcTemplate.update(insertHistory, appId, safeOrigin);

        if (shareOptIn) {
            refreshCompanyResponseStats();
        }

        return appId;
    }

    @Transactional
    public void updateStatus(UUID userId, UUID appId, String newStatus, String origin) {
        if (newStatus == null || newStatus.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must not be blank");
        }
        String normalizedStatus = newStatus.trim().toUpperCase(Locale.ROOT);
        if (!VALID_STATUSES.contains(normalizedStatus)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid status: " + newStatus + ". Allowed: " + VALID_STATUSES
            );
        }

        List<Map<String, Object>> currentRows = jdbcTemplate.queryForList(
                "SELECT status, share_opt_in FROM job_application WHERE id = ? AND user_id = ?",
                appId, userId
        );
        if (currentRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found: " + appId);
        }

        String currentStatus = currentRows.get(0).get("status").toString();
        boolean shareOptIn = Boolean.TRUE.equals(currentRows.get(0).get("share_opt_in"));
        if (currentStatus.equals(normalizedStatus)) {
            return;
        }

        jdbcTemplate.update(
                "UPDATE job_application SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND user_id = ?",
                normalizedStatus, appId, userId
        );

        String insertHistory = """
            INSERT INTO application_status_history (application_id, from_status, to_status, origin)
            VALUES (?, ?, ?, ?)
        """;
        jdbcTemplate.update(insertHistory, appId, currentStatus, normalizedStatus, origin);

        if (shareOptIn) {
            refreshCompanyResponseStats();
        }
    }

    @Transactional
    public void deleteApplication(UUID userId, UUID appId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT share_opt_in FROM job_application WHERE id = ? AND user_id = ?",
                appId, userId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found: " + appId);
        }
        boolean wasOptedIn = Boolean.TRUE.equals(rows.get(0).get("share_opt_in"));

        jdbcTemplate.update(
                "UPDATE job_source_click SET application_id = NULL WHERE application_id = ? AND user_id = ?",
                appId, userId
        );

        jdbcTemplate.update(
                "DELETE FROM job_application WHERE id = ? AND user_id = ?",
                appId, userId
        );

        if (wasOptedIn) {
            refreshCompanyResponseStats();
        }
    }

    public List<Map<String, Object>> getUserApplications(UUID userId) {
        String sql = """
            SELECT
                ja.id,
                TO_CHAR(ja.applied_date, 'YYYY-MM-DD') AS applied_date,
                ja.status,
                ja.notes,
                ja.company_category,
                ja.share_opt_in,
                c.id AS company_id,
                c.canonical_name AS company_name,
                c.industry AS company_industry,
                rc.id AS role_id,
                rc.name AS role_name,
                js.id AS source_id,
                js.name AS source_name,
                rv.id AS resume_version_id,
                rv.label AS resume_version
            FROM job_application ja
            JOIN company c ON c.id = ja.company_id
            JOIN role_canonical rc ON rc.id = ja.role_id
            JOIN job_source js ON js.id = ja.source_id
            LEFT JOIN resume_version rv ON rv.id = ja.resume_version_id
            WHERE ja.user_id = ?
            ORDER BY ja.applied_date DESC, ja.created_at DESC
        """;
        return jdbcTemplate.queryForList(sql, userId);
    }

    // --- Job Sources, Click-throughs & Click Prompts ---

    public List<Map<String, Object>> getActiveSources() {
        return jdbcTemplate.queryForList(
                "SELECT id, name, category, base_url FROM job_source WHERE active = TRUE ORDER BY name ASC"
        );
    }

    public String getSourceBaseUrl(UUID sourceId) {
        List<String> urls = jdbcTemplate.queryForList(
                "SELECT base_url FROM job_source WHERE id = ? AND active = TRUE",
                String.class, sourceId
        );
        if (urls.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Active job source not found: " + sourceId);
        }
        return urls.get(0);
    }

    @Transactional
    public ClickRecordResult recordSourceClick(UUID userId, UUID sourceId) {
        String baseUrl = getSourceBaseUrl(sourceId);
        UUID clickId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO job_source_click (id, user_id, source_id) VALUES (?, ?, ?)",
                clickId, userId, sourceId
        );
        return new ClickRecordResult(clickId, baseUrl);
    }

    public List<Map<String, Object>> getUnresolvedClickPrompts(UUID userId) {
        String sql = """
            SELECT
                jsc.id,
                jsc.source_id,
                js.name AS source_name,
                js.base_url,
                jsc.clicked_at
            FROM job_source_click jsc
            JOIN job_source js ON js.id = jsc.source_id
            WHERE jsc.user_id = ?
              AND jsc.resolved_at IS NULL
            ORDER BY jsc.clicked_at DESC
            LIMIT 10
        """;
        return jdbcTemplate.queryForList(sql, userId);
    }

    @Transactional
    public void resolveClickPrompt(UUID userId, UUID clickId, String outcome, UUID applicationId) {
        if (outcome == null || outcome.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "outcome must not be blank");
        }
        String normalizedOutcome = outcome.trim().toUpperCase(Locale.ROOT);
        if (!VALID_CLICK_OUTCOMES.contains(normalizedOutcome)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid outcome: " + outcome + ". Allowed: " + VALID_CLICK_OUTCOMES
            );
        }
        if (applicationId != null && !exists(
                "SELECT 1 FROM job_application WHERE id = ? AND user_id = ?", applicationId, userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found for user: " + applicationId);
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE job_source_click
                SET resolved_at = CURRENT_TIMESTAMP, outcome = ?, application_id = ?
                WHERE id = ? AND user_id = ? AND resolved_at IS NULL
                """,
                normalizedOutcome, applicationId, clickId, userId
        );
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unresolved click prompt not found: " + clickId);
        }
    }

    // --- Resume Versions ---

    public List<Map<String, Object>> getResumeVersions(UUID userId) {
        return jdbcTemplate.queryForList(
                "SELECT id, label, created_at FROM resume_version WHERE user_id = ? ORDER BY created_at DESC",
                userId
        );
    }

    @Transactional
    public Map<String, Object> createResumeVersion(UUID userId, String label) {
        if (label == null || label.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "label must not be blank");
        }
        String cleanLabel = label.trim();
        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT id, label, created_at FROM resume_version WHERE user_id = ? AND label = ?",
                userId, cleanLabel
        );
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO resume_version (id, user_id, label) VALUES (?, ?, ?)",
                id, userId, cleanLabel
        );
        return jdbcTemplate.queryForMap(
                "SELECT id, label, created_at FROM resume_version WHERE id = ?",
                id
        );
    }

    // --- Automated NO_RESPONSE Scheduler (Spec F10) ---

    @Scheduled(cron = "0 0 2 * * *")
    @Transactional
    public void scheduledMarkNoResponse() {
        markStaleApplicationsAsNoResponse(30);
    }

    @Transactional
    public int markStaleApplicationsAsNoResponse(int windowDays) {
        LocalDate cutoff = LocalDate.now().minusDays(Math.max(1, windowDays));
        List<Map<String, Object>> staleApps = jdbcTemplate.queryForList(
                """
                SELECT id, status, share_opt_in
                FROM job_application
                WHERE status IN ('APPLIED', 'ACKNOWLEDGED')
                  AND applied_date <= ?
                """,
                Date.valueOf(cutoff)
        );

        if (staleApps.isEmpty()) {
            return 0;
        }

        boolean anyOptIn = false;
        for (Map<String, Object> row : staleApps) {
            UUID appId = (UUID) row.get("id");
            String fromStatus = row.get("status").toString();
            if (Boolean.TRUE.equals(row.get("share_opt_in"))) {
                anyOptIn = true;
            }
            jdbcTemplate.update(
                    "UPDATE job_application SET status = 'NO_RESPONSE', updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                    appId
            );
            jdbcTemplate.update(
                    "INSERT INTO application_status_history (application_id, from_status, to_status, origin) VALUES (?, ?, 'NO_RESPONSE', 'SYSTEM')",
                    appId, fromStatus
            );
        }

        if (anyOptIn) {
            refreshCompanyResponseStats();
        }
        return staleApps.size();
    }

    public void refreshCompanyResponseStats() {
        jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY mv_company_response_stats");
    }

    private String normalizeCategory(String raw) {
        if (raw == null || raw.isBlank()) {
            return "OTHER";
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_CATEGORIES.contains(norm)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid companyCategory: " + raw + ". Allowed: " + VALID_CATEGORIES
            );
        }
        return norm;
    }

    private UUID resolveCompanyId(UUID companyId, String companyName, String category) {
        if (companyId != null) {
            if (!exists("SELECT 1 FROM company WHERE id = ?", companyId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Company not found: " + companyId);
            }
            return companyId;
        }
        if (companyName == null || companyName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Either companyId or companyName is required");
        }
        String trimmed = companyName.trim();
        String normalized = trimmed.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        if (normalized.isEmpty()) {
            normalized = trimmed.toLowerCase(Locale.ROOT);
        }
        List<UUID> matched = jdbcTemplate.queryForList(
                """
                SELECT id FROM company
                WHERE (normalized_name = ? OR LOWER(canonical_name) = LOWER(?))
                  AND COALESCE(is_synthetic, FALSE) = FALSE
                LIMIT 1
                """,
                UUID.class, normalized, trimmed
        );
        if (!matched.isEmpty()) {
            return matched.get(0);
        }
        UUID newId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO company (id, canonical_name, normalized_name, industry, is_synthetic)
                VALUES (?, ?, ?, ?, FALSE)
                """,
                newId, trimmed, normalized, category
        );
        return newId;
    }

    private UUID resolveRoleId(UUID roleId, String roleName) {
        if (roleId != null) {
            if (!exists("SELECT 1 FROM role_canonical WHERE id = ?", roleId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Role not found: " + roleId);
            }
            return roleId;
        }
        if (roleName == null || roleName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Either roleId or roleName is required");
        }
        String trimmed = roleName.trim();
        List<UUID> matched = jdbcTemplate.queryForList(
                "SELECT id FROM role_canonical WHERE LOWER(name) = LOWER(?) LIMIT 1",
                UUID.class, trimmed
        );
        if (!matched.isEmpty()) {
            return matched.get(0);
        }
        UUID newId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO role_canonical (id, name, family, level) VALUES (?, ?, 'Custom', 2)",
                newId, trimmed
        );
        return newId;
    }

    private void validateSourceAndResume(UUID userId, UUID sourceId, UUID resumeVersionId) {
        if (!exists("SELECT 1 FROM job_source WHERE id = ? AND active = TRUE", sourceId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Active job source not found: " + sourceId);
        }
        if (resumeVersionId != null && !exists(
                "SELECT 1 FROM resume_version WHERE id = ? AND user_id = ?", resumeVersionId, userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resume version not found for user: " + resumeVersionId);
        }
    }

    private boolean exists(String sql, Object... args) {
        return !jdbcTemplate.queryForList(sql, args).isEmpty();
    }

    public record ClickRecordResult(UUID clickId, String redirectUrl) {}
}