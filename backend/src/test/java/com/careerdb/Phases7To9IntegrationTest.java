package com.careerdb;

import com.careerdb.ai.AnalyticsToolsSession;
import com.careerdb.ai.AskService;
import com.careerdb.auth.dto.AuthResponse;
import com.careerdb.auth.dto.RegisterRequest;
import com.careerdb.common.KaplanMeierCalculator;
import com.careerdb.common.KaplanMeierCalculator.DurationEvent;
import com.careerdb.common.KaplanMeierCalculator.KaplanMeierResult;
import com.careerdb.promotion.PromotionService.PromotionBenchmarkResponse;
import com.careerdb.trajectory.TrajectoryService;
import com.careerdb.trajectory.dto.TrajectoryDtos.EvaluationResponse;
import com.careerdb.trajectory.dto.TrajectoryDtos.NextRolePrediction;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictRequest;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles({"test", "generate"})
@Testcontainers
class Phases7To9IntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16")
                    .asCompatibleSubstituteFor("postgres")
    );

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TrajectoryService trajectoryService;

    @Autowired
    private AskService askService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void testTrajectoryPredictGetAndPostWithBackoffAndConsistencyCheck() throws Exception {
        // 1. Verify GET /api/trajectory/predict?currentRole=Senior works (previously broken)
        MvcResult getRes = mockMvc.perform(get("/api/trajectory/predict")
                        .param("currentRole", "Senior"))
                .andExpect(status().isOk())
                .andReturn();

        PredictResponse getBody = objectMapper.readValue(
                getRes.getResponse().getContentAsString(), PredictResponse.class);
        assertThat(getBody.currentRoleName()).contains("Senior");
        assertThat(getBody.predictions()).isNotEmpty();
        assertThat(getBody.sampleSize()).isGreaterThanOrEqualTo(5L);
        assertThat(getBody.explanation()).isNotBlank();

        // 2. Verify POST /api/trajectory/predict with roleId + optional industry
        UUID engineerId = UUID.fromString(jdbcTemplate.queryForObject(
                "SELECT id::text FROM role_canonical WHERE name = 'Engineer' LIMIT 1",
                String.class
        ));
        PredictRequest postReq = new PredictRequest(engineerId, "FINTECH", 3);
        MvcResult postRes = mockMvc.perform(post("/api/trajectory/predict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(postReq)))
                .andExpect(status().isOk())
                .andReturn();

        PredictResponse postBody = objectMapper.readValue(
                postRes.getResponse().getContentAsString(), PredictResponse.class);
        assertThat(postBody.predictions()).isNotEmpty();
        assertThat(postBody.backoffLevel()).isIn("ROLE_INDUSTRY", "ROLE", "LEVEL");

        // 3. Verify time-split evaluation endpoint returns valid accuracies
        MvcResult evalRes = mockMvc.perform(get("/api/trajectory/evaluation")
                        .param("splitDate", "2023-01-01"))
                .andExpect(status().isOk())
                .andReturn();
        EvaluationResponse evalBody = objectMapper.readValue(
                evalRes.getResponse().getContentAsString(), EvaluationResponse.class);
        assertThat(evalBody.trainTransitions()).isGreaterThan(0);
        assertThat(evalBody.testTransitions()).isGreaterThan(0);
        assertThat(evalBody.top1Accuracy()).isGreaterThanOrEqualTo(evalBody.baselineTop1Accuracy());

        // 4. Verify numeric factual-consistency post-check rejects hallucinated numbers
        List<NextRolePrediction> samplePreds = postBody.predictions();
        NextRolePrediction topPred = samplePreds.get(0);
        String validText = "Based on " + postBody.sampleSize() + " transitions, "
                + topPred.roleName() + " has a " + topPred.probabilityPercent() + "% share.";
        String hallucinatedText = "Based on 999999 transitions, " + topPred.roleName() + " has a 99.9% share.";
        assertThat(trajectoryService.passesNumericConsistencyCheck(
                validText, postBody.currentLevel(), postBody.sampleSize(), samplePreds)).isTrue();
        assertThat(trajectoryService.passesNumericConsistencyCheck(
                hallucinatedText, postBody.currentLevel(), postBody.sampleSize(), samplePreds)).isFalse();
    }

    @Test
    void testKaplanMeierAndPromotionBenchmarkPlantedPatterns() throws Exception {
        // Unit check on hand-computed Kaplan-Meier fixture
        List<DurationEvent> fixture = List.of(
                new DurationEvent(100, true),
                new DurationEvent(200, false),
                new DurationEvent(300, true),
                new DurationEvent(400, true)
        );
        KaplanMeierResult km = KaplanMeierCalculator.compute(fixture);
        // S(100) = 0.75, S(300) = 0.75 * (1 - 1/2) = 0.375 <= 0.5 -> median = 300
        assertThat(km.medianDays()).isEqualTo(300.0);
        assertThat(km.q25Days()).isEqualTo(100.0);

        // Planted pattern check: Halden Global Consulting (fast 0.7x) vs Meridian Infotech (slow 1.4x)
        String fastId = jdbcTemplate.queryForObject(
                "SELECT id::text FROM company WHERE canonical_name = 'Halden Global Consulting'",
                String.class
        );
        String slowId = jdbcTemplate.queryForObject(
                "SELECT id::text FROM company WHERE canonical_name = 'Meridian Infotech'",
                String.class
        );

        MvcResult fastRes = mockMvc.perform(get("/api/companies/{id}/promotion", fastId)
                        .param("fromLevel", "1")
                        .param("toLevel", "3"))
                .andExpect(status().isOk())
                .andReturn();
        PromotionBenchmarkResponse fastPromo = objectMapper.readValue(
                fastRes.getResponse().getContentAsString(), PromotionBenchmarkResponse.class);

        MvcResult slowRes = mockMvc.perform(get("/api/companies/{id}/promotion", slowId)
                        .param("fromLevel", "1")
                        .param("toLevel", "3"))
                .andExpect(status().isOk())
                .andReturn();
        PromotionBenchmarkResponse slowPromo = objectMapper.readValue(
                slowRes.getResponse().getContentAsString(), PromotionBenchmarkResponse.class);

        assertThat(fastPromo.caveat()).contains("right-censoring");
        if (!fastPromo.suppressed() && !slowPromo.suppressed()
                && fastPromo.medianDays() != null && slowPromo.medianDays() != null) {
            assertThat(fastPromo.medianDays()).isLessThan(slowPromo.medianDays());
        }

        // Invalid level range rejected with 400
        mockMvc.perform(get("/api/companies/{id}/promotion", fastId)
                        .param("fromLevel", "3")
                        .param("toLevel", "2"))
                .andExpect(status().isBadRequest());

        // Compare endpoint (F5)
        MvcResult cmpRes = mockMvc.perform(get("/api/compare")
                        .param("a", fastId)
                        .param("b", slowId))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> cmpMap = objectMapper.readValue(
                cmpRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(cmpMap).containsKeys("companyA", "companyB");
    }

    @Test
    void testAskAssistantSecurityAndToolValidation() throws Exception {
        // 1. Unauthenticated /api/ask returns 401
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Which fintech companies have the highest boomerang rate?\"}"))
                .andExpect(status().isUnauthorized());

        // 2. Validate fixed analytics tools directly (enum checks, UUID validation, k=5 filtering)
        AnalyticsToolsSession session = askService.createToolsSession();

        List<Map<String, Object>> fintechTop = session.topCompaniesBy("BOOMERANG_RATE", "FINTECH", 5);
        assertThat(fintechTop).isNotEmpty();
        for (Map<String, Object> row : fintechTop) {
            assertThat(row.get("industry")).isEqualTo("FINTECH");
            assertThat(((Number) row.get("sample_size")).longValue()).isGreaterThanOrEqualTo(5L);
        }
        assertThat(session.getTraces()).hasSize(1);
        assertThat(session.getLastChart().chartType()).isEqualTo("RANKING");

        assertThatThrownBy(() -> session.topCompaniesBy("INVALID_SQL_METRIC", "FINTECH", 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> session.topCompaniesBy("HEADCOUNT", "UNKNOWN_INDUSTRY", 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> session.getCompanyMetrics("not-a-uuid"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> session.getCompanyMetrics(UUID.randomUUID().toString()))
                .isInstanceOf(IllegalArgumentException.class);

        // 3. Authenticated /api/ask executes validated tool fallback when Ollama is offline (never fabricates answers)
        RegisterRequest reg = new RegisterRequest("ask-user@example.com", "strongPassword123");
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reg)))
                .andExpect(status().isCreated())
                .andReturn();
        AuthResponse auth = objectMapper.readValue(regRes.getResponse().getContentAsString(), AuthResponse.class);

        MvcResult askRes = mockMvc.perform(post("/api/ask")
                        .header("Authorization", "Bearer " + auth.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Which fintech companies have the highest boomerang rate?\"}"))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, Object> askBody = objectMapper.readValue(
                askRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(askBody.get("usedFallback")).isEqualTo(true);
        assertThat((List<?>) askBody.get("toolCalls")).isNotEmpty();
        assertThat(askBody.get("answer").toString()).containsIgnoringCase("PayVeda");
    }
}
