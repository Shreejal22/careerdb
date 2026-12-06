package com.careerdb.trajectory;

import com.careerdb.ai.LlmClientService;
import com.careerdb.role.RoleCanonical;
import com.careerdb.role.RoleCanonicalRepository;
import com.careerdb.trajectory.dto.TrajectoryDtos.EvaluationResponse;
import com.careerdb.trajectory.dto.TrajectoryDtos.NextRolePrediction;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F8 Trajectory Predictor: Markov chain over canonical roles with additive smoothing,
 * 3-level backoff (role+industry -> role -> level), k=5 privacy filtering,
 * time-split evaluation, and factually post-checked LLM explanations.
 */
@Service
public class TrajectoryService {

    private static final int K_ANONYMITY = 5;
    private static final int MIN_SAMPLE_FOR_BACKOFF = 20;
    private static final double SMOOTHING_ALPHA = 1.0;
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b\\d+(?:\\.\\d+)?\\b");

    private final JdbcTemplate jdbcTemplate;
    private final RoleCanonicalRepository roleRepository;
    private final LlmClientService llmClientService;

    public TrajectoryService(
            JdbcTemplate jdbcTemplate,
            RoleCanonicalRepository roleRepository,
            LlmClientService llmClientService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.roleRepository = roleRepository;
        this.llmClientService = llmClientService;
    }

    public PredictResponse predictNextRolesByName(String currentRoleName, String industry, int limit) {
        if (currentRoleName == null || currentRoleName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "currentRole must not be blank");
        }
        String q = currentRoleName.trim().toLowerCase(Locale.ROOT);
        List<UUID> matches = jdbcTemplate.query(
                """
                SELECT id FROM role_canonical
                WHERE LOWER(name) LIKE '%' || ? || '%'
                   OR similarity(LOWER(name), ?) > 0.2
                ORDER BY
                    CASE WHEN LOWER(name) = ? THEN 0 ELSE 1 END,
                    GREATEST(similarity(LOWER(name), ?), word_similarity(?, LOWER(name))) DESC,
                    level ASC
                LIMIT 1
                """,
                (rs, rowNum) -> UUID.fromString(rs.getString("id")),
                q, q, q, q, q
        );

        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No matching role found for: " + currentRoleName);
        }
        return predictNextRoles(matches.get(0), industry, limit);
    }

    public PredictResponse predictNextRoles(UUID roleId, String industry, int limit) {
        int clampedLimit = Math.max(1, Math.min(10, limit));
        RoleCanonical currentRole = roleRepository.findById(roleId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Role not found: " + roleId));

        String normalizedIndustry = (industry != null && !industry.isBlank())
                ? industry.trim().toUpperCase(Locale.ROOT)
                : null;

        List<TransitionRow> candidates = List.of();
        String backoffLevel = "ROLE";
        long totalSample = 0L;

        // Level 1: P(B | A, industry)
        if (normalizedIndustry != null) {
            List<TransitionRow> industryRows = fetchTransitionsByRoleAndIndustry(roleId, normalizedIndustry);
            long industryTotal = sumCounts(industryRows);
            List<TransitionRow> filtered = filterKAnonymity(industryRows);
            if (industryTotal >= MIN_SAMPLE_FOR_BACKOFF && !filtered.isEmpty()) {
                candidates = filtered;
                totalSample = industryTotal;
                backoffLevel = "ROLE_INDUSTRY";
            }
        }

        // Level 2: P(B | A)
        if (candidates.isEmpty()) {
            List<TransitionRow> roleRows = fetchTransitionsByRole(roleId);
            long roleTotal = sumCounts(roleRows);
            List<TransitionRow> filtered = filterKAnonymity(roleRows);
            if (roleTotal >= MIN_SAMPLE_FOR_BACKOFF && !filtered.isEmpty()) {
                candidates = filtered;
                totalSample = roleTotal;
                backoffLevel = "ROLE";
            } else if (!filtered.isEmpty()) {
                // Keep as fallback if level backoff also yields fewer
                candidates = filtered;
                totalSample = roleTotal;
                backoffLevel = "ROLE";
            }
        }

        // Level 3: Backoff to P(B | level(A)) when (A, industry) and A have < MIN_SAMPLE_FOR_BACKOFF
        if (totalSample < MIN_SAMPLE_FOR_BACKOFF) {
            List<TransitionRow> levelRows = fetchTransitionsByLevel(currentRole.getLevel(), roleId);
            long levelTotal = sumCounts(levelRows);
            List<TransitionRow> filteredLevel = filterKAnonymity(levelRows);
            if (levelTotal > totalSample && !filteredLevel.isEmpty()) {
                candidates = filteredLevel;
                totalSample = levelTotal;
                backoffLevel = "LEVEL";
            }
        }

        if (candidates.isEmpty() || totalSample < K_ANONYMITY) {
            String emptyExplanation = "Not enough historical transition data (k >= " + K_ANONYMITY
                    + ") is available to predict next roles from " + currentRole.getName() + ".";
            return new PredictResponse(
                    currentRole.getId(),
                    currentRole.getName(),
                    currentRole.getFamily(),
                    currentRole.getLevel(),
                    normalizedIndustry,
                    backoffLevel,
                    totalSample,
                    true,
                    List.of(),
                    emptyExplanation,
                    "TEMPLATE",
                    true
            );
        }

        int vocabSize = Math.max(1, candidates.size());
        double denominator = totalSample + SMOOTHING_ALPHA * vocabSize;

        List<NextRolePrediction> predictions = candidates.stream()
                .limit(clampedLimit)
                .map(row -> {
                    double prob = (row.count() + SMOOTHING_ALPHA) / denominator;
                    double roundedProb = Math.round(prob * 1000.0) / 1000.0;
                    double roundedPct = Math.round(prob * 1000.0) / 10.0;
                    return new NextRolePrediction(
                            row.toRoleId(),
                            row.roleName(),
                            row.family(),
                            row.level(),
                            row.count(),
                            roundedProb,
                            roundedPct
                    );
                })
                .toList();

        ExplanationResult explanation = buildGroundedExplanation(
                currentRole, normalizedIndustry, backoffLevel, totalSample, predictions);

        return new PredictResponse(
                currentRole.getId(),
                currentRole.getName(),
                currentRole.getFamily(),
                currentRole.getLevel(),
                normalizedIndustry,
                backoffLevel,
                totalSample,
                false,
                predictions,
                explanation.text(),
                explanation.source(),
                explanation.groundedCheckPassed()
        );
    }

    /**
     * Evaluates the Markov-chain-with-backoff predictor on a chronological train/test split (Spec 8.7).
     */
    public EvaluationResponse evaluateTimeSplit(LocalDate splitDate) {
        LocalDate effectiveSplit = splitDate != null ? splitDate : LocalDate.of(2023, 1, 1);

        List<RoleCanonical> allRoles = roleRepository.findAll();
        Map<UUID, RoleCanonical> roleById = new HashMap<>();
        for (RoleCanonical r : allRoles) {
            roleById.put(r.getId(), r);
        }

        String sql = """
            WITH role_history AS (
                SELECT
                    e.role_id AS from_role_id,
                    LEAD(e.role_id) OVER (PARTITION BY e.person_id ORDER BY e.start_date, e.id) AS to_role_id,
                    LEAD(e.start_date) OVER (PARTITION BY e.person_id ORDER BY e.start_date, e.id) AS next_start_date,
                    COALESCE(c.industry, 'UNKNOWN') AS industry
                FROM employment e
                JOIN person p ON p.id = e.person_id
                LEFT JOIN company c ON c.id = e.company_id
                WHERE p.deleted_at IS NULL
                  AND e.role_id IS NOT NULL
            )
            SELECT from_role_id, to_role_id, industry, next_start_date
            FROM role_history
            WHERE to_role_id IS NOT NULL
              AND from_role_id != to_role_id
        """;

        List<RawTransition> allTransitions = jdbcTemplate.query(sql, (rs, rowNum) -> new RawTransition(
                UUID.fromString(rs.getString("from_role_id")),
                UUID.fromString(rs.getString("to_role_id")),
                rs.getString("industry"),
                rs.getDate("next_start_date").toLocalDate()
        ));

        List<RawTransition> train = new ArrayList<>();
        List<RawTransition> test = new ArrayList<>();
        for (RawTransition t : allTransitions) {
            if (t.nextStartDate().isBefore(effectiveSplit)) {
                train.add(t);
            } else {
                test.add(t);
            }
        }

        if (train.isEmpty() || test.isEmpty()) {
            return new EvaluationResponse(effectiveSplit.toString(), train.size(), test.size(),
                    0.0, 0.0, 0.0, 0.0, "N/A");
        }

        // Build train counts
        Map<String, Map<UUID, Long>> roleIndustryCounts = new HashMap<>();
        Map<UUID, Map<UUID, Long>> roleCounts = new HashMap<>();
        Map<Integer, Map<UUID, Long>> levelCounts = new HashMap<>();
        Map<UUID, Long> globalCounts = new HashMap<>();

        for (RawTransition t : train) {
            roleIndustryCounts
                    .computeIfAbsent(t.fromRoleId() + "|" + t.industry(), k -> new HashMap<>())
                    .merge(t.toRoleId(), 1L, Long::sum);
            roleCounts
                    .computeIfAbsent(t.fromRoleId(), k -> new HashMap<>())
                    .merge(t.toRoleId(), 1L, Long::sum);
            RoleCanonical fromRole = roleById.get(t.fromRoleId());
            if (fromRole != null) {
                levelCounts
                        .computeIfAbsent(fromRole.getLevel(), k -> new HashMap<>())
                        .merge(t.toRoleId(), 1L, Long::sum);
            }
            globalCounts.merge(t.toRoleId(), 1L, Long::sum);
        }

        List<UUID> baselineTop3 = globalCounts.entrySet().stream()
                .sorted(Map.Entry.<UUID, Long>comparingByValue().reversed())
                .limit(3)
                .map(Map.Entry::getKey)
                .toList();
        UUID baselineTop1 = baselineTop3.isEmpty() ? null : baselineTop3.get(0);
        String baselineName = baselineTop1 != null && roleById.containsKey(baselineTop1)
                ? roleById.get(baselineTop1).getName()
                : "N/A";

        long modelTop1Hits = 0;
        long modelTop3Hits = 0;
        long baseTop1Hits = 0;
        long baseTop3Hits = 0;

        for (RawTransition t : test) {
            Map<UUID, Long> selectedCounts = selectBackoffCounts(
                    t.fromRoleId(), t.industry(), roleById,
                    roleIndustryCounts, roleCounts, levelCounts, globalCounts
            );

            List<UUID> predictedTop3 = selectedCounts.entrySet().stream()
                    .sorted(Map.Entry.<UUID, Long>comparingByValue().reversed())
                    .limit(3)
                    .map(Map.Entry::getKey)
                    .toList();

            if (!predictedTop3.isEmpty() && predictedTop3.get(0).equals(t.toRoleId())) {
                modelTop1Hits++;
            }
            if (predictedTop3.contains(t.toRoleId())) {
                modelTop3Hits++;
            }
            if (baselineTop1 != null && baselineTop1.equals(t.toRoleId())) {
                baseTop1Hits++;
            }
            if (baselineTop3.contains(t.toRoleId())) {
                baseTop3Hits++;
            }
        }

        double nTest = test.size();
        return new EvaluationResponse(
                effectiveSplit.toString(),
                train.size(),
                test.size(),
                round4(modelTop1Hits / nTest),
                round4(modelTop3Hits / nTest),
                round4(baseTop1Hits / nTest),
                round4(baseTop3Hits / nTest),
                baselineName
        );
    }

    private Map<UUID, Long> selectBackoffCounts(
            UUID fromRoleId,
            String industry,
            Map<UUID, RoleCanonical> roleById,
            Map<String, Map<UUID, Long>> roleIndustryCounts,
            Map<UUID, Map<UUID, Long>> roleCounts,
            Map<Integer, Map<UUID, Long>> levelCounts,
            Map<UUID, Long> globalCounts
    ) {
        Map<UUID, Long> ri = roleIndustryCounts.getOrDefault(fromRoleId + "|" + industry, Map.of());
        if (sumValues(ri) >= MIN_SAMPLE_FOR_BACKOFF) {
            return ri;
        }
        Map<UUID, Long> r = roleCounts.getOrDefault(fromRoleId, Map.of());
        if (sumValues(r) >= MIN_SAMPLE_FOR_BACKOFF) {
            return r;
        }
        RoleCanonical fromRole = roleById.get(fromRoleId);
        if (fromRole != null) {
            Map<UUID, Long> lvl = levelCounts.getOrDefault(fromRole.getLevel(), Map.of());
            if (!lvl.isEmpty()) {
                return lvl;
            }
        }
        return !r.isEmpty() ? r : globalCounts;
    }

    private ExplanationResult buildGroundedExplanation(
            RoleCanonical currentRole,
            String industry,
            String backoffLevel,
            long sampleSize,
            List<NextRolePrediction> predictions
    ) {
        String templated = buildTemplatedExplanation(currentRole, industry, backoffLevel, sampleSize, predictions);

        StringBuilder table = new StringBuilder();
        table.append("Current role: ").append(currentRole.getName())
                .append(" (level ").append(currentRole.getLevel()).append(")\n");
        if (industry != null) {
            table.append("Industry: ").append(industry).append("\n");
        }
        table.append("Backoff level: ").append(backoffLevel).append("\n");
        table.append("Sample size: ").append(sampleSize).append("\n");
        table.append("Top next roles:\n");
        for (NextRolePrediction p : predictions) {
            table.append("- ").append(p.roleName())
                    .append(": ").append(p.probabilityPercent()).append("%")
                    .append(" (").append(p.transitionCount()).append(" transitions)\n");
        }

        String systemPrompt = """
                You are a career analytics assistant.
                Write a concise 2-3 sentence plain-language summary of the career trajectory table below.
                STRICT RULE: Use ONLY the numbers explicitly present in the table (probabilities, sample size, transition counts).
                Do NOT invent, round differently, or introduce any new numbers or percentages.
                """;

        String cacheKey = currentRole.getId() + "|" + (industry == null ? "ALL" : industry)
                + "|" + backoffLevel + "|" + sampleSize + "|" + predictions.size();

        Optional<LlmClientService.LlmCallResult> llmResult =
                llmClientService.generateText("trajectory_explain", cacheKey, systemPrompt, table.toString());

        if (llmResult.isPresent()) {
            String candidateText = llmResult.get().content();
            if (passesNumericConsistencyCheck(candidateText, currentRole.getLevel(), sampleSize, predictions)) {
                return new ExplanationResult(candidateText, "LLM", true);
            }
            return new ExplanationResult(templated, "TEMPLATE", false);
        }

        return new ExplanationResult(templated, "TEMPLATE", true);
    }

    /**
     * Spec 9.4 post-check: parses every number in LLM output and rejects if any differs from model numbers.
     */
    public boolean passesNumericConsistencyCheck(
            String text,
            int currentLevel,
            long sampleSize,
            List<NextRolePrediction> predictions
    ) {
        if (text == null || text.isBlank()) {
            return false;
        }
        Set<String> allowed = new HashSet<>();
        allowed.add(String.valueOf(currentLevel));
        allowed.add(String.valueOf(sampleSize));
        allowed.add(String.valueOf(predictions.size()));
        for (int i = 1; i <= predictions.size(); i++) {
            allowed.add(String.valueOf(i));
        }
        for (NextRolePrediction p : predictions) {
            allowed.add(String.valueOf(p.transitionCount()));
            allowed.add(String.valueOf(p.level()));
            allowed.add(String.format(Locale.US, "%.1f", p.probabilityPercent()));
            allowed.add(String.format(Locale.US, "%.3f", p.probability()));
            // Also allow integer form if .0 (e.g., 50 for 50.0)
            if (p.probabilityPercent() == Math.floor(p.probabilityPercent())) {
                allowed.add(String.valueOf((long) p.probabilityPercent()));
            }
        }

        Matcher matcher = NUMBER_PATTERN.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            if (!allowed.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private String buildTemplatedExplanation(
            RoleCanonical currentRole,
            String industry,
            String backoffLevel,
            long sampleSize,
            List<NextRolePrediction> predictions
    ) {
        String scope = switch (backoffLevel) {
            case "ROLE_INDUSTRY" -> "within the " + industry + " industry";
            case "LEVEL" -> "backed off to level-" + currentRole.getLevel() + " roles across the dataset";
            default -> "across all industries";
        };
        NextRolePrediction top = predictions.get(0);
        StringBuilder sb = new StringBuilder();
        sb.append("Based on ").append(sampleSize).append(" observed transitions ").append(scope)
                .append(", the most common next role after ").append(currentRole.getName())
                .append(" is ").append(top.roleName()).append(" (").append(top.probabilityPercent())
                .append("%, ").append(top.transitionCount()).append(" transitions)");
        if (predictions.size() > 1) {
            NextRolePrediction second = predictions.get(1);
            sb.append(", followed by ").append(second.roleName())
                    .append(" (").append(second.probabilityPercent()).append("%)");
        }
        sb.append(".");
        return sb.toString();
    }

    private List<TransitionRow> fetchTransitionsByRoleAndIndustry(UUID roleId, String industry) {
        return jdbcTemplate.query(
                """
                SELECT rt.to_role_id, rc.name AS role_name, rc.family, rc.level, rt.n AS cnt
                FROM mv_role_transitions rt
                JOIN role_canonical rc ON rc.id = rt.to_role_id
                WHERE rt.from_role_id = ?
                  AND UPPER(rt.industry) = ?
                ORDER BY rt.n DESC, rc.level ASC, rc.name ASC
                """,
                (rs, rowNum) -> new TransitionRow(
                        UUID.fromString(rs.getString("to_role_id")),
                        rs.getString("role_name"),
                        rs.getString("family"),
                        rs.getInt("level"),
                        rs.getLong("cnt")
                ),
                roleId, industry
        );
    }

    private List<TransitionRow> fetchTransitionsByRole(UUID roleId) {
        return jdbcTemplate.query(
                """
                SELECT rt.to_role_id, rc.name AS role_name, rc.family, rc.level, SUM(rt.n) AS cnt
                FROM mv_role_transitions rt
                JOIN role_canonical rc ON rc.id = rt.to_role_id
                WHERE rt.from_role_id = ?
                GROUP BY rt.to_role_id, rc.name, rc.family, rc.level
                ORDER BY cnt DESC, rc.level ASC, rc.name ASC
                """,
                (rs, rowNum) -> new TransitionRow(
                        UUID.fromString(rs.getString("to_role_id")),
                        rs.getString("role_name"),
                        rs.getString("family"),
                        rs.getInt("level"),
                        rs.getLong("cnt")
                ),
                roleId
        );
    }

    private List<TransitionRow> fetchTransitionsByLevel(int level, UUID excludedFromRoleId) {
        return jdbcTemplate.query(
                """
                SELECT rt.to_role_id, rc_to.name AS role_name, rc_to.family, rc_to.level, SUM(rt.n) AS cnt
                FROM mv_role_transitions rt
                JOIN role_canonical rc_from ON rc_from.id = rt.from_role_id
                JOIN role_canonical rc_to ON rc_to.id = rt.to_role_id
                WHERE rc_from.level = ?
                  AND rt.to_role_id != ?
                GROUP BY rt.to_role_id, rc_to.name, rc_to.family, rc_to.level
                ORDER BY cnt DESC, rc_to.level ASC, rc_to.name ASC
                """,
                (rs, rowNum) -> new TransitionRow(
                        UUID.fromString(rs.getString("to_role_id")),
                        rs.getString("role_name"),
                        rs.getString("family"),
                        rs.getInt("level"),
                        rs.getLong("cnt")
                ),
                level, excludedFromRoleId
        );
    }

    private List<TransitionRow> filterKAnonymity(List<TransitionRow> rows) {
        return rows.stream().filter(r -> r.count() >= K_ANONYMITY).toList();
    }

    private long sumCounts(List<TransitionRow> rows) {
        return rows.stream().mapToLong(TransitionRow::count).sum();
    }

    private long sumValues(Map<UUID, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    private double round4(double val) {
        return Math.round(val * 10000.0) / 10000.0;
    }

    private record TransitionRow(UUID toRoleId, String roleName, String family, int level, long count) {}
    private record RawTransition(UUID fromRoleId, UUID toRoleId, String industry, LocalDate nextStartDate) {}
    private record ExplanationResult(String text, String source, boolean groundedCheckPassed) {}
}