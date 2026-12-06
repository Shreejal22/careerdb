package com.careerdb.ai;

import com.careerdb.analytics.AnalyticsService;
import com.careerdb.analytics.CompanyComparisonService;
import com.careerdb.analytics.CompanyComparisonService.TopMetric;
import com.careerdb.company.CompanyRepository;
import com.careerdb.promotion.PromotionService;
import com.careerdb.promotion.PromotionService.PromotionBenchmarkResponse;
import com.careerdb.role.RoleCanonicalRepository;
import com.careerdb.trajectory.TrajectoryService;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictResponse;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.*;

/**
 * Per-request Spring AI tool bean exposing ONLY the 6 fixed, validated analytics tools
 * defined in Spec Section 9.5. All arguments are strictly validated against UUIDs/enums,
 * and k-anonymity (k = 5) is enforced by the underlying services.
 */
public class AnalyticsToolsSession {

    private static final Set<String> ALLOWED_INDUSTRIES = Set.of(
            "IT_SERVICES", "CONSULTING", "PRODUCT", "FINTECH", "ECOMMERCE", "FOOD_DELIVERY", "HARDWARE"
    );

    private final CompanyRepository companyRepository;
    private final RoleCanonicalRepository roleRepository;
    private final AnalyticsService analyticsService;
    private final CompanyComparisonService comparisonService;
    private final PromotionService promotionService;
    private final TrajectoryService trajectoryService;

    private final List<ToolTrace> traces = new ArrayList<>();
    private ChartPayload lastChart;

    public AnalyticsToolsSession(
            CompanyRepository companyRepository,
            RoleCanonicalRepository roleRepository,
            AnalyticsService analyticsService,
            CompanyComparisonService comparisonService,
            PromotionService promotionService,
            TrajectoryService trajectoryService
    ) {
        this.companyRepository = companyRepository;
        this.roleRepository = roleRepository;
        this.analyticsService = analyticsService;
        this.comparisonService = comparisonService;
        this.promotionService = promotionService;
        this.trajectoryService = trajectoryService;
    }

    @Tool(name = "get_company_metrics", description = "Get headcount, tenure, boomerang rate, and promotion median for an existing company UUID.")
    public Map<String, Object> getCompanyMetrics(
            @ToolParam(description = "UUID of the company") String companyId
    ) {
        UUID id = parseExistingCompanyId(companyId);
        Map<String, Object> snapshot = comparisonService.getCompanySnapshot(id);
        traces.add(new ToolTrace("get_company_metrics", Map.of("company_id", id.toString())));
        lastChart = new ChartPayload("COMPANY_SUMMARY", "Company Metrics: " + snapshot.get("canonicalName"), snapshot);
        return snapshot;
    }

    @Tool(name = "compare_companies", description = "Compare two existing companies side-by-side by UUID.")
    public Map<String, Object> compareCompanies(
            @ToolParam(description = "UUID of first company") String companyA,
            @ToolParam(description = "UUID of second company") String companyB
    ) {
        UUID idA = parseExistingCompanyId(companyA);
        UUID idB = parseExistingCompanyId(companyB);
        Map<String, Object> compared = comparisonService.compareCompanies(idA, idB);
        traces.add(new ToolTrace("compare_companies", Map.of("company_a", idA.toString(), "company_b", idB.toString())));
        lastChart = new ChartPayload("COMPARISON", "Company Comparison", compared);
        return compared;
    }

    @Tool(name = "top_companies_by", description = "Rank companies by HEADCOUNT, BOOMERANG_RATE, MEDIAN_TENURE, or FASTEST_PROMOTION, optionally filtered by industry.")
    public List<Map<String, Object>> topCompaniesBy(
            @ToolParam(description = "Metric enum: HEADCOUNT, BOOMERANG_RATE, MEDIAN_TENURE, or FASTEST_PROMOTION") String metric,
            @ToolParam(required = false, description = "Optional industry enum: IT_SERVICES, CONSULTING, PRODUCT, FINTECH, ECOMMERCE, FOOD_DELIVERY, HARDWARE") String industry,
            @ToolParam(required = false, description = "Maximum number of results (1-20, default 5)") Integer limit
    ) {
        TopMetric parsedMetric = parseMetric(metric);
        String validatedIndustry = validateOptionalIndustry(industry);
        int clampedLimit = limit != null ? Math.max(1, Math.min(20, limit)) : 5;

        List<Map<String, Object>> ranked = comparisonService.topCompaniesBy(parsedMetric, validatedIndustry, clampedLimit);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("metric", parsedMetric.name());
        if (validatedIndustry != null) args.put("industry", validatedIndustry);
        args.put("limit", clampedLimit);
        traces.add(new ToolTrace("top_companies_by", args));
        lastChart = new ChartPayload("RANKING", "Top Companies by " + parsedMetric.name(), ranked);
        return ranked;
    }

    @Tool(name = "get_alumni_flow", description = "Get top destination companies for leavers of a company UUID.")
    public List<Map<String, Object>> getAlumniFlow(
            @ToolParam(description = "UUID of the company") String companyId,
            @ToolParam(required = false, description = "Maximum number of destinations (1-20, default 10)") Integer limit
    ) {
        UUID id = parseExistingCompanyId(companyId);
        int clampedLimit = limit != null ? Math.max(1, Math.min(20, limit)) : 10;
        List<Map<String, Object>> flow = analyticsService.getAlumniFlow(id, clampedLimit);
        traces.add(new ToolTrace("get_alumni_flow", Map.of("company_id", id.toString(), "limit", clampedLimit)));
        lastChart = new ChartPayload("ALUMNI_FLOW", "Alumni Destinations", flow);
        return flow;
    }

    @Tool(name = "get_promotion_benchmark", description = "Estimate Kaplan-Meier median promotion time between two seniority levels (1-5) at a company UUID.")
    public PromotionBenchmarkResponse getPromotionBenchmark(
            @ToolParam(description = "UUID of the company") String companyId,
            @ToolParam(required = false, description = "Starting level 1-4 (default 1)") Integer fromLevel,
            @ToolParam(required = false, description = "Target level 2-5 (default 3)") Integer toLevel
    ) {
        UUID id = parseExistingCompanyId(companyId);
        int from = fromLevel != null ? fromLevel : 1;
        int to = toLevel != null ? toLevel : 3;
        if (from < 1 || to > 5 || from >= to) {
            throw new IllegalArgumentException("Levels must satisfy 1 <= fromLevel < toLevel <= 5");
        }
        PromotionBenchmarkResponse response = promotionService.getPromotionBenchmark(id, from, to);
        traces.add(new ToolTrace("get_promotion_benchmark", Map.of(
                "company_id", id.toString(),
                "from_level", from,
                "to_level", to
        )));
        lastChart = new ChartPayload("PROMOTION", "Promotion Survival Curve", response);
        return response;
    }

    @Tool(name = "predict_next_roles", description = "Predict likely next roles from a canonical role UUID, optionally conditioned on industry.")
    public PredictResponse predictNextRoles(
            @ToolParam(description = "UUID of the canonical role") String roleId,
            @ToolParam(required = false, description = "Optional industry enum") String industry
    ) {
        UUID id = parseExistingRoleId(roleId);
        String validatedIndustry = validateOptionalIndustry(industry);
        PredictResponse response = trajectoryService.predictNextRoles(id, validatedIndustry, 3);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("role_id", id.toString());
        if (validatedIndustry != null) args.put("industry", validatedIndustry);
        traces.add(new ToolTrace("predict_next_roles", args));
        lastChart = new ChartPayload("TRAJECTORY", "Next Role Probabilities", response);
        return response;
    }

    public List<ToolTrace> getTraces() {
        return List.copyOf(traces);
    }

    public ChartPayload getLastChart() {
        return lastChart;
    }

    private UUID parseExistingCompanyId(String raw) {
        UUID id = parseUuid(raw, "company_id");
        if (!companyRepository.existsById(id)) {
            throw new IllegalArgumentException("Unknown company_id: " + id);
        }
        return id;
    }

    private UUID parseExistingRoleId(String raw) {
        UUID id = parseUuid(raw, "role_id");
        if (!roleRepository.existsById(id)) {
            throw new IllegalArgumentException("Unknown role_id: " + id);
        }
        return id;
    }

    private UUID parseUuid(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Missing required argument: " + field);
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid UUID for " + field + ": " + raw);
        }
    }

    private TopMetric parseMetric(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Missing required argument: metric");
        }
        try {
            return TopMetric.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid metric '" + raw + "'. Allowed: " + Arrays.toString(TopMetric.values()));
        }
    }

    private String validateOptionalIndustry(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_INDUSTRIES.contains(normalized)) {
            throw new IllegalArgumentException("Invalid industry '" + raw + "'. Allowed: " + ALLOWED_INDUSTRIES);
        }
        return normalized;
    }

    public record ToolTrace(String toolName, Map<String, Object> arguments) {}

    public record ChartPayload(String chartType, String title, Object data) {}
}
