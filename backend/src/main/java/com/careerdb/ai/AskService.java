package com.careerdb.ai;

import com.careerdb.ai.AnalyticsToolsSession.ChartPayload;
import com.careerdb.ai.AnalyticsToolsSession.ToolTrace;
import com.careerdb.analytics.AnalyticsService;
import com.careerdb.analytics.CompanyComparisonService;
import com.careerdb.company.Company;
import com.careerdb.company.CompanyRepository;
import com.careerdb.promotion.PromotionService;
import com.careerdb.promotion.PromotionService.PromotionBenchmarkResponse;
import com.careerdb.role.RoleCanonical;
import com.careerdb.role.RoleCanonicalRepository;
import com.careerdb.trajectory.TrajectoryService;
import com.careerdb.trajectory.dto.TrajectoryDtos.NextRolePrediction;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictResponse;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F9 Ask-the-Data Assistant: orchestrates Spring AI tool calling over fixed analytics functions
 * with per-user Bucket4j rate limiting, strict no-SQL grounding, and deterministic tool-router fallback
 * when no LLM provider is running.
 */
@Service
public class AskService {

    private static final String SYSTEM_PROMPT = """
            You are CareerDB's analytics assistant.
            Answer the user's question ONLY by calling the provided analytics tools.
            Rules:
            1. Never fabricate numbers, company names, or statistics; cite exact tool outputs.
            2. Never generate or mention raw SQL.
            3. Remind the user that CareerDB's demo dataset is synthetic and respects k=5 k-anonymity.
            4. If an argument (like a company UUID or role UUID) is missing and needed, ask the user to supply or select it from search rather than guessing an ID.
            """;

    private static final Pattern TOP_N_PATTERN = Pattern.compile("\\btop\\s+(\\d{1,2})\\b", Pattern.CASE_INSENSITIVE);

    private final LlmClientService llmClientService;
    private final CompanyRepository companyRepository;
    private final RoleCanonicalRepository roleRepository;
    private final AnalyticsService analyticsService;
    private final CompanyComparisonService comparisonService;
    private final PromotionService promotionService;
    private final TrajectoryService trajectoryService;
    private final ConcurrentHashMap<UUID, Bucket> userBuckets = new ConcurrentHashMap<>();

    public AskService(
            LlmClientService llmClientService,
            CompanyRepository companyRepository,
            RoleCanonicalRepository roleRepository,
            AnalyticsService analyticsService,
            CompanyComparisonService comparisonService,
            PromotionService promotionService,
            TrajectoryService trajectoryService
    ) {
        this.llmClientService = llmClientService;
        this.companyRepository = companyRepository;
        this.roleRepository = roleRepository;
        this.analyticsService = analyticsService;
        this.comparisonService = comparisonService;
        this.promotionService = promotionService;
        this.trajectoryService = trajectoryService;
    }

    public AskResponse ask(UUID userId, String question) {
        if (question == null || question.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question must not be blank");
        }
        enforceRateLimit(userId);

        AnalyticsToolsSession session = createToolsSession();

        Optional<LlmClientService.LlmCallResult> result =
                llmClientService.callWithTools(SYSTEM_PROMPT, question.trim(), session);

        if (result.isPresent()) {
            return new AskResponse(
                    result.get().content(),
                    result.get().model(),
                    result.get().latencyMs(),
                    false,
                    session.getTraces(),
                    session.getLastChart()
            );
        }

        // Graceful fallback: route deterministically to the same 6 validated analytics tools
        long start = System.currentTimeMillis();
        String fallbackAnswer = routeDeterministically(question.trim(), session);
        long latency = System.currentTimeMillis() - start;

        return new AskResponse(
                fallbackAnswer,
                "deterministic-tool-router (Ollama offline)",
                latency,
                true,
                session.getTraces(),
                session.getLastChart()
        );
    }

    public AnalyticsToolsSession createToolsSession() {
        return new AnalyticsToolsSession(
                companyRepository,
                roleRepository,
                analyticsService,
                comparisonService,
                promotionService,
                trajectoryService
        );
    }

    private String routeDeterministically(String question, AnalyticsToolsSession session) {
        String lower = question.toLowerCase(Locale.ROOT);
        String industry = detectIndustry(lower);
        int limit = detectLimit(lower, 5);

        List<Company> mentionedCompanies = findMentionedCompanies(lower);
        Optional<RoleCanonical> mentionedRole = findMentionedRole(lower);

        // 1. Compare two companies
        if ((lower.contains("compare") || lower.contains(" vs ") || lower.contains("versus"))
                && mentionedCompanies.size() >= 2) {
            Company a = mentionedCompanies.get(0);
            Company b = mentionedCompanies.get(1);
            Map<String, Object> cmp = session.compareCompanies(a.getId().toString(), b.getId().toString());
            @SuppressWarnings("unchecked")
            Map<String, Object> snapA = (Map<String, Object>) cmp.get("companyA");
            @SuppressWarnings("unchecked")
            Map<String, Object> snapB = (Map<String, Object>) cmp.get("companyB");
            return String.format(Locale.US,
                    "Side-by-side comparison for %s vs %s (synthetic dataset, k >= 5 enforced): "
                            + "%s latest headcount = %s; %s latest headcount = %s.",
                    a.getCanonicalName(), b.getCanonicalName(),
                    a.getCanonicalName(), snapA.get("latestHeadcount"),
                    b.getCanonicalName(), snapB.get("latestHeadcount"));
        }

        // 2. Next role / trajectory prediction
        if (mentionedRole.isPresent()
                && (lower.contains("next role") || lower.contains("trajectory")
                || lower.contains("after ") || lower.contains("career path"))) {
            RoleCanonical role = mentionedRole.get();
            PredictResponse pred = session.predictNextRoles(role.getId().toString(), industry);
            if (pred.predictions().isEmpty()) {
                return pred.explanation();
            }
            NextRolePrediction top = pred.predictions().get(0);
            return pred.explanation() + " Top transition: " + top.roleName()
                    + " (" + top.probabilityPercent() + "%).";
        }

        // 3. Alumni flow for a company
        if (!mentionedCompanies.isEmpty()
                && (lower.contains("alumni") || lower.contains("leave")
                || lower.contains("destination") || lower.contains("where do"))) {
            Company c = mentionedCompanies.get(0);
            List<Map<String, Object>> flow = session.getAlumniFlow(c.getId().toString(), 10);
            if (flow.isEmpty()) {
                return "No alumni destinations for " + c.getCanonicalName() + " met the k = 5 anonymity threshold.";
            }
            StringBuilder sb = new StringBuilder("Top alumni destinations after leaving ")
                    .append(c.getCanonicalName()).append(" (synthetic dataset, k >= 5): ");
            for (int i = 0; i < Math.min(5, flow.size()); i++) {
                Map<String, Object> row = flow.get(i);
                if (i > 0) sb.append(", ");
                sb.append(row.get("destination_name")).append(" (").append(row.get("transitions")).append(")");
            }
            sb.append(".");
            return sb.toString();
        }

        // 4. Promotion benchmark for a specific company
        if (!mentionedCompanies.isEmpty() && lower.contains("promot")) {
            Company c = mentionedCompanies.get(0);
            PromotionBenchmarkResponse promo = session.getPromotionBenchmark(c.getId().toString(), 1, 3);
            if (promo.suppressed()) {
                return "Not enough data (sample size " + promo.sampleSize()
                        + " < k = 5) for " + c.getCanonicalName() + " promotion benchmark.";
            }
            return String.format(Locale.US,
                    "Promotion speed at %s (Level 1 to Level 3+, N = %d): Kaplan-Meier median = %s months. %s",
                    c.getCanonicalName(), promo.sampleSize(),
                    promo.medianMonths() != null ? promo.medianMonths() : "not reached",
                    promo.caveat());
        }

        // 5. General metrics for a specific company
        if (!mentionedCompanies.isEmpty()) {
            Company c = mentionedCompanies.get(0);
            Map<String, Object> snap = session.getCompanyMetrics(c.getId().toString());
            @SuppressWarnings("unchecked")
            Map<String, Object> tb = (Map<String, Object>) snap.get("tenureAndBoomerang");
            return String.format(Locale.US,
                    "Summary for %s (%s, synthetic dataset): latest headcount = %s, "
                            + "boomerang rate = %s%%, sample size = %s stints.",
                    c.getCanonicalName(), c.getIndustry(),
                    snap.get("latestHeadcount"),
                    tb.get("boomerang_rate") != null ? String.format(Locale.US, "%.1f", ((Number) tb.get("boomerang_rate")).doubleValue()) : "suppressed",
                    tb.get("sample_size"));
        }

        // 6. Ranking / Top companies queries
        String metric = detectTopMetric(lower);
        List<Map<String, Object>> ranked = session.topCompaniesBy(metric, industry, limit);
        if (ranked.isEmpty()) {
            return "No companies met the k = 5 anonymity threshold for that filter.";
        }
        StringBuilder sb = new StringBuilder("Top ").append(ranked.size()).append(" companies by ")
                .append(metric.toLowerCase(Locale.ROOT).replace('_', ' '));
        if (industry != null) {
            sb.append(" in ").append(industry);
        }
        sb.append(" (synthetic dataset, k >= 5): ");
        for (int i = 0; i < ranked.size(); i++) {
            Map<String, Object> row = ranked.get(i);
            if (i > 0) sb.append("; ");
            sb.append(i + 1).append(". ").append(row.get("canonical_name"))
                    .append(" (").append(row.get("value")).append(unitForMetric(metric)).append(")");
        }
        sb.append(".");
        return sb.toString();
    }

    private String detectTopMetric(String lower) {
        if (lower.contains("boomerang") || lower.contains("return")) return "BOOMERANG_RATE";
        if (lower.contains("promot") || lower.contains("fast")) return "FASTEST_PROMOTION";
        if (lower.contains("tenure") || lower.contains("longest") || lower.contains("stay")) return "MEDIAN_TENURE";
        return "HEADCOUNT";
    }

    private String unitForMetric(String metric) {
        return switch (metric) {
            case "BOOMERANG_RATE" -> "%";
            case "MEDIAN_TENURE", "FASTEST_PROMOTION" -> " mo";
            default -> " employees";
        };
    }

    private String detectIndustry(String lower) {
        if (lower.contains("fintech")) return "FINTECH";
        if (lower.contains("it_services") || lower.contains("it services") || lower.contains("it service")) return "IT_SERVICES";
        if (lower.contains("consulting")) return "CONSULTING";
        if (lower.contains("food_delivery") || lower.contains("food delivery") || lower.contains("quick commerce")) return "FOOD_DELIVERY";
        if (lower.contains("ecommerce") || lower.contains("e-commerce")) return "ECOMMERCE";
        if (lower.contains("hardware")) return "HARDWARE";
        if (lower.contains("product")) return "PRODUCT";
        return null;
    }

    private int detectLimit(String lower, int defaultLimit) {
        Matcher m = TOP_N_PATTERN.matcher(lower);
        if (m.find()) {
            int val = Integer.parseInt(m.group(1));
            return Math.max(1, Math.min(20, val));
        }
        return defaultLimit;
    }

    private List<Company> findMentionedCompanies(String lower) {
        List<Company> matches = new ArrayList<>();
        List<Company> all = companyRepository.findAll();
        all.sort(Comparator.comparingInt((Company c) -> c.getCanonicalName().length()).reversed());
        for (Company c : all) {
            if (lower.contains(c.getCanonicalName().toLowerCase(Locale.ROOT))) {
                matches.add(c);
                if (matches.size() >= 2) break;
            }
        }
        return matches;
    }

    private Optional<RoleCanonical> findMentionedRole(String lower) {
        List<RoleCanonical> all = roleRepository.findAll();
        all.sort(Comparator.comparingInt((RoleCanonical r) -> r.getName().length()).reversed());
        for (RoleCanonical r : all) {
            if (lower.contains(r.getName().toLowerCase(Locale.ROOT))) {
                return Optional.of(r);
            }
        }
        return Optional.empty();
    }

    private void enforceRateLimit(UUID userId) {
        Bucket bucket = userBuckets.computeIfAbsent(userId, id ->
                Bucket.builder()
                        .addLimit(Bandwidth.builder()
                                .capacity(15)
                                .refillGreedy(15, Duration.ofMinutes(1))
                                .build())
                        .build()
        );
        if (!bucket.tryConsume(1)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded for /api/ask");
        }
    }

    public record AskResponse(
            String answer,
            String model,
            long latencyMs,
            boolean usedFallback,
            List<ToolTrace> toolCalls,
            ChartPayload chart
    ) {}
}
