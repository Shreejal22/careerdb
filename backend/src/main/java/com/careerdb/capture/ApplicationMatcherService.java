package com.careerdb.capture;

import com.careerdb.application.ApplicationService;
import com.careerdb.capture.EmailClassifierService.ClassifiedSignal;
import com.careerdb.common.CompanyNameNormalizer;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Stage 3: Matches classified email signals against the user's applications and writes
 * privacy-preserving metadata (message hash + extracted signal only, never email subject/body).
 */
@Service
public class ApplicationMatcherService {

    private static final double AUTO_APPLY_CONFIDENCE_THRESHOLD = 0.85;
    private static final int RECEIPT_COMPANY_WINDOW_DAYS = 7;
    private static final int INGEST_DUPLICATE_WINDOW_DAYS = 3;
    private static final String PLACEHOLDER_ROLE = "general role";

    private final JdbcTemplate jdbcTemplate;
    private final ApplicationService applicationService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ApplicationMatcherService(JdbcTemplate jdbcTemplate, ApplicationService applicationService) {
        this.jdbcTemplate = jdbcTemplate;
        this.applicationService = applicationService;
    }

    @Transactional
    public MatchOutcome processEmailSignal(
            UUID userId,
            String messageId,
            String senderDomain,
            LocalDate receivedDate,
            ClassifiedSignal signal
    ) {
        return processEmailSignal(userId, messageId, senderDomain, receivedDate, signal, false);
    }

    @Transactional
    public MatchOutcome processEmailSignal(
            UUID userId,
            String messageId,
            String senderDomain,
            LocalDate receivedDate,
            ClassifiedSignal signal,
            boolean autoLogNewApplications
    ) {
        String messageHash = TokenCryptoService.sha256Hex(messageId);
        List<UUID> existing = jdbcTemplate.queryForList(
                "SELECT id FROM email_signal WHERE user_id = ? AND message_hash = ?",
                UUID.class, userId, messageHash
        );
        if (!existing.isEmpty()) {
            return new MatchOutcome(existing.get(0), false, false);
        }

        if ("other".equals(signal.signalType())) {
            UUID signalId = insertEmailSignal(userId, messageHash, senderDomain, signal.signalType(),
                    signal.confidence(), null, false);
            return new MatchOutcome(signalId, false, false);
        }

        List<Map<String, Object>> candidates = findCandidateApplications(
                userId, signal.companyName(), senderDomain, signal.roleTitle(), receivedDate);

        boolean isApplyReceipt = "applied_confirmation".equals(signal.signalType())
                || "acknowledged".equals(signal.signalType());
        if (candidates.isEmpty() && isApplyReceipt) {
            // Extension-first: a receipt email for an application the extension already logged should
            // attach to it even when the email's role wording differs from the job page.
            List<Map<String, Object>> sameCompany = findCompanyApplications(
                    userId, signal.companyName(), senderDomain,
                    receivedDate.minusDays(RECEIPT_COMPANY_WINDOW_DAYS), receivedDate.plusDays(1));
            String emailRole = signal.roleTitle() == null ? "" : signal.roleTitle().trim();
            if (sameCompany.size() == 1) {
                if (emailRole.isBlank() || PLACEHOLDER_ROLE.equalsIgnoreCase(emailRole)) {
                    candidates = sameCompany;
                } else {
                    // Receipt names a different role than the only recent application: let the user decide
                    // instead of silently merging into it or auto-creating a possible duplicate.
                    return queueForReview(userId, messageHash, senderDomain, receivedDate, signal, sameCompany);
                }
            }
        }

        if ("applied_confirmation".equals(signal.signalType()) && candidates.size() == 1) {
            UUID appId = (UUID) candidates.get(0).get("id");
            UUID signalId = insertEmailSignal(userId, messageHash, senderDomain, signal.signalType(),
                    signal.confidence(), appId, false);
            return new MatchOutcome(signalId, false, false);
        }

        String targetStatus = mapSignalToStatus(signal.signalType());
        if (candidates.size() == 1
                && signal.confidence() >= AUTO_APPLY_CONFIDENCE_THRESHOLD
                && targetStatus != null
                && !"applied_confirmation".equals(signal.signalType())) {
            UUID appId = (UUID) candidates.get(0).get("id");
            applicationService.updateStatus(userId, appId, targetStatus, "EMAIL");
            UUID signalId = insertEmailSignal(userId, messageHash, senderDomain, signal.signalType(),
                    signal.confidence(), appId, false);
            return new MatchOutcome(signalId, true, false);
        }

        if (autoLogNewApplications
                && candidates.isEmpty()
                && signal.confidence() >= AUTO_APPLY_CONFIDENCE_THRESHOLD
                && ("applied_confirmation".equals(signal.signalType()) || "acknowledged".equals(signal.signalType()))
                && signal.companyName() != null
                && !signal.companyName().isBlank()) {
            UUID sourceId = resolveSourceByDomain(senderDomain);
            String roleTitle = signal.roleTitle() != null && !signal.roleTitle().isBlank()
                    ? signal.roleTitle()
                    : "General Role";
            UUID appId = applicationService.createApplication(
                    userId, null, signal.companyName(), null, roleTitle, sourceId, null,
                    receivedDate, "Auto-logged from email (" + senderDomain + ")", "OTHER", false, "EMAIL"
            );
            if ("acknowledged".equals(signal.signalType())) {
                applicationService.updateStatus(userId, appId, "ACKNOWLEDGED", "EMAIL");
            }
            UUID signalId = insertEmailSignal(userId, messageHash, senderDomain, signal.signalType(),
                    signal.confidence(), appId, false);
            return new MatchOutcome(signalId, true, false);
        }

        return queueForReview(userId, messageHash, senderDomain, receivedDate, signal, candidates);
    }

    private MatchOutcome queueForReview(
            UUID userId,
            String messageHash,
            String senderDomain,
            LocalDate receivedDate,
            ClassifiedSignal signal,
            List<Map<String, Object>> candidates
    ) {
        String targetStatus = mapSignalToStatus(signal.signalType());
        UUID candidateAppId = candidates.isEmpty() ? null : (UUID) candidates.get(0).get("id");
        UUID signalId = insertEmailSignal(userId, messageHash, senderDomain, signal.signalType(),
                signal.confidence(), candidateAppId, true);

        String itemType = "applied_confirmation".equals(signal.signalType()) || candidates.size() != 1
                ? "APPLICATION_MATCH"
                : "EMAIL_SIGNAL";

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("emailSignalId", signalId.toString());
        payload.put("signalType", signal.signalType());
        payload.put("targetStatus", targetStatus != null ? targetStatus : "APPLIED");
        payload.put("companyName", signal.companyName());
        payload.put("roleTitle", signal.roleTitle());
        payload.put("senderDomain", senderDomain != null ? senderDomain : "");
        payload.put("receivedDate", receivedDate.toString());
        payload.put("confidence", signal.confidence());
        if (candidateAppId != null) {
            payload.put("candidateApplicationId", candidateAppId.toString());
            payload.put("candidateCompany", candidates.get(0).get("company_name"));
            payload.put("candidateRole", candidates.get(0).get("role_name"));
        }

        insertReviewItem(userId, itemType, "EMAIL", payload);
        return new MatchOutcome(signalId, false, true);
    }

    /**
     * Returns an existing application for the same company and a compatible role logged within a few days
     * of {@code appliedDate}, so repeated captures (extension re-fires, extension after email) never duplicate.
     */
    public Optional<UUID> findRecentDuplicate(UUID userId, String companyName, String roleTitle, LocalDate appliedDate) {
        return findCompanyApplications(
                userId, companyName, null,
                appliedDate.minusDays(INGEST_DUPLICATE_WINDOW_DAYS), appliedDate.plusDays(INGEST_DUPLICATE_WINDOW_DAYS))
                .stream()
                .filter(row -> isSameIngestedRole(String.valueOf(row.get("role_name")), roleTitle))
                .map(row -> (UUID) row.get("id"))
                .findFirst();
    }

    private List<Map<String, Object>> findCandidateApplications(
            UUID userId,
            String companyName,
            String senderDomain,
            String roleTitle,
            LocalDate receivedDate
    ) {
        return findCompanyApplications(userId, companyName, senderDomain,
                receivedDate.minusDays(60), receivedDate.plusDays(2))
                .stream()
                .filter(row -> roleMatches(String.valueOf(row.get("role_name")), roleTitle))
                .toList();
    }

    private List<Map<String, Object>> findCompanyApplications(
            UUID userId,
            String companyName,
            String senderDomain,
            LocalDate windowStart,
            LocalDate windowEnd
    ) {
        List<Map<String, Object>> apps = jdbcTemplate.queryForList(
                """
                SELECT
                    ja.id,
                    ja.applied_date,
                    ja.status,
                    c.canonical_name AS company_name,
                    c.normalized_name AS company_norm,
                    rc.name AS role_name
                FROM job_application ja
                JOIN company c ON c.id = ja.company_id
                JOIN role_canonical rc ON rc.id = ja.role_id
                WHERE ja.user_id = ?
                  AND ja.applied_date BETWEEN ? AND ?
                ORDER BY ja.applied_date DESC
                """,
                userId, Date.valueOf(windowStart), Date.valueOf(windowEnd)
        );

        String normCompany = CompanyNameNormalizer.normalize(companyName == null ? "" : companyName);
        String domainStem = senderDomain == null ? "" : senderDomain.split("\\.")[0].toLowerCase(Locale.ROOT);

        return apps.stream().filter(row -> {
            String appCompanyNorm = String.valueOf(row.get("company_norm")).toLowerCase(Locale.ROOT);
            String appCompanyCanon = String.valueOf(row.get("company_name")).toLowerCase(Locale.ROOT);
            return (!normCompany.isBlank()
                    && (appCompanyNorm.contains(normCompany) || normCompany.contains(appCompanyNorm)
                    || appCompanyCanon.contains(normCompany)))
                    || (!domainStem.isBlank() && domainStem.length() >= 3 && appCompanyNorm.contains(domainStem));
        }).toList();
    }

    private static boolean roleMatches(String appRoleRaw, String roleTitle) {
        String normRole = roleTitle == null ? "" : roleTitle.trim().toLowerCase(Locale.ROOT);
        if (normRole.isBlank()) {
            return true;
        }
        String appRole = appRoleRaw == null ? "" : appRoleRaw.trim().toLowerCase(Locale.ROOT);
        return appRole.contains(normRole) || normRole.contains(appRole) || sharesSignificantWord(appRole, normRole);
    }

    /** Stricter than {@link #roleMatches}: "Backend Engineer" and "Frontend Engineer" are different applications. */
    private static boolean isSameIngestedRole(String appRoleRaw, String roleTitle) {
        String normRole = normalizeTitle(roleTitle);
        String appRole = normalizeTitle(appRoleRaw);
        if (PLACEHOLDER_ROLE.equals(appRole)) {
            return true;
        }
        return !normRole.isBlank() && !appRole.isBlank()
                && (containsWords(appRole, normRole) || containsWords(normRole, appRole));
    }

    /** Whole-word containment: "platform engineer 1234" is not inside "platform engineer 12345". */
    private static boolean containsWords(String haystack, String needle) {
        return (" " + haystack + " ").contains(" " + needle + " ");
    }

    private static String normalizeTitle(String title) {
        if (title == null) {
            return "";
        }
        // "+" and "#" only matter as language suffixes (C++, C#), not as requisition markers (#1234)
        return title.toLowerCase(Locale.ROOT)
                .replaceAll("(?<![\\p{L}+])[+#]", " ")
                .replaceAll("[^\\p{L}\\p{N}+#]+", " ")
                .trim();
    }

    private static boolean sharesSignificantWord(String a, String b) {
        for (String token : a.split("\\s+")) {
            if (token.length() >= 4 && b.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static String mapSignalToStatus(String signalType) {
        return switch (signalType) {
            case "acknowledged" -> "ACKNOWLEDGED";
            case "interview_invite" -> "INTERVIEWING";
            case "offer" -> "OFFERED";
            case "rejection" -> "REJECTED";
            case "applied_confirmation" -> "APPLIED";
            default -> null;
        };
    }

    private UUID insertEmailSignal(
            UUID userId,
            String messageHash,
            String senderDomain,
            String signalType,
            double confidence,
            UUID matchedAppId,
            boolean needsReview
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO email_signal (
                    id, user_id, message_hash, sender_domain, signal_type, confidence,
                    matched_application_id, needs_review
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, messageHash,
                senderDomain == null || senderDomain.isBlank() ? "unknown" : senderDomain,
                signalType, confidence, matchedAppId, needsReview
        );
        return id;
    }

    public UUID insertReviewItem(UUID userId, String itemType, String sourceKind, Map<String, Object> payload) {
        UUID id = UUID.randomUUID();
        try {
            String json = objectMapper.writeValueAsString(payload);
            jdbcTemplate.update(
                    """
                    INSERT INTO review_queue_item (id, user_id, item_type, source_kind, payload, status)
                    VALUES (?, ?, ?, ?, ?::jsonb, 'PENDING')
                    """,
                    id, userId, itemType, sourceKind, json
            );
            return id;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize review queue payload", ex);
        }
    }

    private UUID resolveSourceByDomain(String senderDomain) {
        String dom = senderDomain == null ? "" : senderDomain.toLowerCase(Locale.ROOT);
        if (dom.contains("linkedin")) {
            return lookupSourceByName("LinkedIn");
        }
        if (dom.contains("naukri")) {
            return lookupSourceByName("Naukri");
        }
        if (dom.contains("indeed")) {
            return lookupSourceByName("Indeed");
        }
        if (dom.contains("wellfound") || dom.contains("angel.co")) {
            return lookupSourceByName("Wellfound");
        }
        if (dom.contains("internshala")) {
            return lookupSourceByName("Internshala");
        }
        if (dom.contains("unstop")) {
            return lookupSourceByName("Unstop");
        }
        if (dom.contains("instahyre")) {
            return lookupSourceByName("Instahyre");
        }
        if (dom.contains("cutshort")) {
            return lookupSourceByName("Cutshort");
        }
        if (dom.contains("foundit")) {
            return lookupSourceByName("Foundit");
        }
        return lookupSourceByName("Direct");
    }

    private UUID lookupSourceByName(String name) {
        List<UUID> matches = jdbcTemplate.queryForList(
                "SELECT id FROM job_source WHERE active = TRUE AND LOWER(name) = LOWER(?) LIMIT 1",
                UUID.class, name
        );
        if (!matches.isEmpty()) {
            return matches.get(0);
        }
        return jdbcTemplate.queryForObject(
                "SELECT id FROM job_source WHERE active = TRUE ORDER BY name ASC LIMIT 1",
                UUID.class
        );
    }

    public record MatchOutcome(UUID signalId, boolean autoApplied, boolean queuedForReview) {}
}
