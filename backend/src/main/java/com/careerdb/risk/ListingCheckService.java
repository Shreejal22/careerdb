package com.careerdb.risk;

import com.careerdb.ai.LlmClientService;
import com.careerdb.capture.TokenCryptoService;
import com.careerdb.risk.ListingRuleEngine.RiskSignal;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Evaluates user-pasted listing text using deterministic rules + offline ONNX classifier,
 * then asks the LLM only to phrase explanations neutrally. Never fetches URLs or stores raw listing text.
 */
@Service
public class ListingCheckService {

    private static final Pattern ACCUSATORY_WORDS = Pattern.compile(
            "\\b(fake|scam|scammer|fraud|fraudulent|criminal|illegal)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private final ListingRuleEngine ruleEngine;
    private final OnnxRiskScorer onnxScorer;
    private final LlmClientService llmClientService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ListingCheckService(
            ListingRuleEngine ruleEngine,
            OnnxRiskScorer onnxScorer,
            LlmClientService llmClientService,
            JdbcTemplate jdbcTemplate
    ) {
        this.ruleEngine = ruleEngine;
        this.onnxScorer = onnxScorer;
        this.llmClientService = llmClientService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public ListingCheckResult checkListing(
            UUID userId,
            String listingText,
            String companyName,
            String contactEmail,
            String applyUrl
    ) {
        String normalizedText = listingText.trim().replaceAll("\\s+", " ");
        String textHash = TokenCryptoService.sha256Hex(normalizedText.toLowerCase(Locale.ROOT));

        String combinedInput = buildModelInput(normalizedText, companyName, contactEmail, applyUrl);
        List<RiskSignal> signals = ruleEngine.evaluate(normalizedText, companyName, contactEmail, applyUrl);
        double onnxProb = onnxScorer.scoreProbability(combinedInput);

        double ruleScore = Math.min(1.0, signals.stream().mapToDouble(RiskSignal::weight).sum());
        double riskScore = clamp01(0.45 * onnxProb + 0.55 * ruleScore);
        boolean hasHighRule = signals.stream().anyMatch(s -> "HIGH".equals(s.severity()));
        if (hasHighRule) {
            riskScore = Math.max(riskScore, 0.68);
        } else if (signals.isEmpty() && onnxProb < 0.70) {
            riskScore = Math.min(riskScore, 0.34);
        }
        riskScore = Math.round(riskScore * 1000.0) / 1000.0;

        String riskLevel = riskScore >= 0.65 ? "HIGH" : (riskScore >= 0.35 ? "MEDIUM" : "LOW");
        List<String> suggestedChecks = buildSuggestedChecks(signals);
        String summaryExplanation = buildNeutralExplanation(riskLevel, signals, suggestedChecks);

        UUID checkId = UUID.randomUUID();
        try {
            String signalsJson = objectMapper.writeValueAsString(signals);
            jdbcTemplate.update(
                    """
                    INSERT INTO listing_check (id, user_id, text_hash, risk_level, risk_score, signals, model_version)
                    VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)
                    """,
                    checkId, userId, textHash, riskLevel, riskScore, signalsJson, onnxScorer.getModelVersion()
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to persist listing check metadata", ex);
        }

        return new ListingCheckResult(
                checkId,
                textHash,
                riskLevel,
                riskScore,
                Math.round(onnxProb * 1000.0) / 1000.0,
                signals,
                summaryExplanation,
                suggestedChecks,
                onnxScorer.getModelVersion()
        );
    }

    public List<Map<String, Object>> getHistory(UUID userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT id, text_hash, risk_level, risk_score, signals::text AS signals_json, model_version, created_at
                FROM listing_check
                WHERE user_id = ?
                ORDER BY created_at DESC
                LIMIT 25
                """,
                userId
        );
        return rows.stream().map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("textHash", row.get("text_hash"));
            item.put("riskLevel", row.get("risk_level"));
            item.put("riskScore", row.get("risk_score"));
            item.put("modelVersion", row.get("model_version"));
            item.put("createdAt", String.valueOf(row.get("created_at")));
            item.put("signals", parseSignals(String.valueOf(row.get("signals_json"))));
            return item;
        }).toList();
    }

    private String buildNeutralExplanation(
            String riskLevel,
            List<RiskSignal> signals,
            List<String> suggestedChecks
    ) {
        String deterministic = buildDeterministicExplanation(riskLevel, signals);
        if (signals.isEmpty()) {
            return deterministic;
        }

        String systemPrompt = """
                You summarize job-listing risk signals for a job seeker in 2-3 plain, neutral sentences.
                Rules:
                - Explain ONLY the signals provided below.
                - NEVER call a company or person 'fake', 'scam', 'scammer', 'fraud', or 'fraudulent'.
                - Present findings as risk indicators to verify independently, not proof.
                """;
        String signalList = signals.stream()
                .map(s -> "- [" + s.severity() + "] " + s.title() + ": " + s.detail())
                .collect(Collectors.joining("\n"));
        String userPrompt = "Risk level: " + riskLevel + "\nDetected signals:\n" + signalList
                + "\nSuggested checks:\n" + String.join("\n", suggestedChecks);

        String cacheKey = riskLevel + "|" + signals.stream().map(RiskSignal::code).collect(Collectors.joining(","));
        Optional<LlmClientService.LlmCallResult> llmRes = llmClientService.generateText(
                "listing_risk_explain_v1",
                cacheKey,
                systemPrompt,
                userPrompt
        );
        if (llmRes.isPresent()) {
            String candidate = llmRes.get().content();
            if (!ACCUSATORY_WORDS.matcher(candidate).find()) {
                return candidate;
            }
        }
        return deterministic;
    }

    private static String buildDeterministicExplanation(String riskLevel, List<RiskSignal> signals) {
        if (signals.isEmpty()) {
            return "No common risk signals were triggered in the text you provided. Still verify the hiring company's official careers page and recruiter email domain before sharing personal details.";
        }
        String titles = signals.stream().map(RiskSignal::title).collect(Collectors.joining("; "));
        return "Risk level is " + riskLevel + " based on " + signals.size()
                + " detected indicator(s): " + titles
                + ". These indicators highlight patterns worth double-checking independently before you share documents or payments.";
    }

    private static List<String> buildSuggestedChecks(List<RiskSignal> signals) {
        List<String> checks = new ArrayList<>();
        for (RiskSignal signal : signals) {
            if (!checks.contains(signal.suggestedCheck())) {
                checks.add(signal.suggestedCheck());
            }
        }
        if (checks.isEmpty()) {
            checks.add("Verify the role exists on the company's official careers page.");
            checks.add("Confirm emails come from the company's official domain before sharing personal documents.");
        }
        return checks;
    }

    private List<Map<String, Object>> parseSignals(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static String buildModelInput(String text, String companyName, String contactEmail, String applyUrl) {
        StringBuilder sb = new StringBuilder(text);
        if (companyName != null && !companyName.isBlank()) {
            sb.append(" Company: ").append(companyName.trim());
        }
        if (contactEmail != null && !contactEmail.isBlank()) {
            sb.append(" Contact: ").append(contactEmail.trim());
        }
        if (applyUrl != null && !applyUrl.isBlank()) {
            sb.append(" ApplyUrl: ").append(applyUrl.trim());
        }
        return sb.toString();
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    public record ListingCheckResult(
            UUID id,
            String textHash,
            String riskLevel,
            double riskScore,
            double modelProbability,
            List<RiskSignal> signals,
            String summaryExplanation,
            List<String> suggestedChecks,
            String modelVersion
    ) {}
}
