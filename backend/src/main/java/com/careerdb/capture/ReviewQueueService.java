package com.careerdb.capture;

import com.careerdb.application.ApplicationService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lists and resolves uncertain email or browser-extension captures in review_queue_item.
 */
@Service
public class ReviewQueueService {

    private static final Set<String> VALID_OUTCOMES = Set.of("APPROVED", "REJECTED");

    private final JdbcTemplate jdbcTemplate;
    private final ApplicationService applicationService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ReviewQueueService(JdbcTemplate jdbcTemplate, ApplicationService applicationService) {
        this.jdbcTemplate = jdbcTemplate;
        this.applicationService = applicationService;
    }

    public List<Map<String, Object>> getPendingItems(UUID userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT id, item_type, source_kind, payload::text AS payload_json, status, created_at
                FROM review_queue_item
                WHERE user_id = ? AND status = 'PENDING'
                ORDER BY created_at DESC
                """,
                userId
        );
        return rows.stream().map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("itemType", row.get("item_type"));
            item.put("sourceKind", row.get("source_kind"));
            item.put("status", row.get("status"));
            item.put("createdAt", String.valueOf(row.get("created_at")));
            item.put("payload", parsePayload(String.valueOf(row.get("payload_json"))));
            return item;
        }).toList();
    }

    @Transactional
    public void resolveItem(UUID userId, UUID itemId, String outcome, UUID overrideApplicationId, String overrideCompany, String overrideRole) {
        String normOutcome = outcome == null ? "" : outcome.trim().toUpperCase(Locale.ROOT);
        if (!VALID_OUTCOMES.contains(normOutcome)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid outcome: " + outcome);
        }

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT id, item_type, source_kind, payload::text AS payload_json
                FROM review_queue_item
                WHERE id = ? AND user_id = ? AND status = 'PENDING'
                """,
                itemId, userId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pending review item not found: " + itemId);
        }

        Map<String, Object> row = rows.get(0);
        String sourceKind = String.valueOf(row.get("source_kind"));
        Map<String, Object> payload = parsePayload(String.valueOf(row.get("payload_json")));

        if ("APPROVED".equals(normOutcome)) {
            applyApprovedItem(userId, sourceKind, payload, overrideApplicationId, overrideCompany, overrideRole);
        }

        jdbcTemplate.update(
                """
                UPDATE review_queue_item
                SET status = ?, resolved_at = CURRENT_TIMESTAMP
                WHERE id = ? AND user_id = ?
                """,
                normOutcome, itemId, userId
        );

        Object signalIdObj = payload.get("emailSignalId");
        if (signalIdObj != null) {
            jdbcTemplate.update(
                    "UPDATE email_signal SET needs_review = FALSE WHERE id = ? AND user_id = ?",
                    UUID.fromString(signalIdObj.toString()), userId
            );
        }
    }

    private void applyApprovedItem(
            UUID userId,
            String sourceKind,
            Map<String, Object> payload,
            UUID overrideAppId,
            String overrideCompany,
            String overrideRole
    ) {
        String targetStatus = String.valueOf(payload.getOrDefault("targetStatus", "APPLIED"));
        UUID candidateAppId = overrideAppId != null
                ? overrideAppId
                : (payload.get("candidateApplicationId") != null
                        ? UUID.fromString(payload.get("candidateApplicationId").toString())
                        : null);

        if (candidateAppId != null && !"APPLIED".equals(targetStatus)) {
            applicationService.updateStatus(userId, candidateAppId, targetStatus, sourceKind);
            Object signalIdObj = payload.get("emailSignalId");
            if (signalIdObj != null) {
                jdbcTemplate.update(
                        "UPDATE email_signal SET matched_application_id = ? WHERE id = ? AND user_id = ?",
                        candidateAppId, UUID.fromString(signalIdObj.toString()), userId
                );
            }
            return;
        }

        String company = firstNonBlank(overrideCompany, stringVal(payload.get("companyName")), "Unknown Company");
        String role = firstNonBlank(overrideRole, stringVal(payload.get("roleTitle")), "General Role");
        UUID sourceId = resolveJobSourceId(stringVal(payload.get("site")));
        LocalDate appliedDate = parseDate(stringVal(payload.get("receivedDate")));

        UUID appId = applicationService.createApplication(
                userId, null, company, null, role, sourceId, null,
                appliedDate, "Captured via " + sourceKind.toLowerCase(Locale.ROOT), "OTHER", false, sourceKind
        );
        if (!"APPLIED".equals(targetStatus)) {
            applicationService.updateStatus(userId, appId, targetStatus, sourceKind);
        }
    }

    private UUID resolveJobSourceId(String siteHint) {
        if (siteHint != null && !siteHint.isBlank()) {
            List<UUID> matched = jdbcTemplate.queryForList(
                    "SELECT id FROM job_source WHERE active = TRUE AND LOWER(name) LIKE '%' || LOWER(?) || '%' LIMIT 1",
                    UUID.class, siteHint.trim()
            );
            if (!matched.isEmpty()) {
                return matched.get(0);
            }
        }
        return jdbcTemplate.queryForObject(
                "SELECT id FROM job_source WHERE active = TRUE ORDER BY (name = 'Direct') DESC, name ASC LIMIT 1",
                UUID.class
        );
    }

    private Map<String, Object> parsePayload(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private static String stringVal(Object obj) {
        return obj == null ? "" : obj.toString().trim();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static LocalDate parseDate(String raw) {
        try {
            return raw == null || raw.isBlank() ? LocalDate.now() : LocalDate.parse(raw.substring(0, 10));
        } catch (Exception ex) {
            return LocalDate.now();
        }
    }
}
