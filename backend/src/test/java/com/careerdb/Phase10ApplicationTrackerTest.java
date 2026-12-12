package com.careerdb;

import com.careerdb.application.ApplicationMetricsService;
import com.careerdb.application.ApplicationMetricsService.CompanyResponseStatsDto;
import com.careerdb.application.ApplicationService;
import com.careerdb.application.dto.FunnelDto;
import com.careerdb.application.dto.SourceMetricDto;
import com.careerdb.auth.dto.AuthResponse;
import com.careerdb.auth.dto.RegisterRequest;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles({"test", "generate"})
@Testcontainers
class Phase10ApplicationTrackerTest {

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
    private ApplicationMetricsService metricsService;

    @Autowired
    private ApplicationService applicationService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void testApplicationCrudOwnershipValidationAndMetrics() throws Exception {
        String companyId = jdbcTemplate.queryForObject("SELECT id::text FROM company LIMIT 1", String.class);
        String roleId = jdbcTemplate.queryForObject("SELECT id::text FROM role_canonical LIMIT 1", String.class);
        String sourceId = jdbcTemplate.queryForObject(
                "SELECT id::text FROM job_source WHERE name = 'LinkedIn'", String.class);

        // 1. Unauthenticated POST /api/applications returns 401
        mockMvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        // 2. Register User A and User B
        AuthResponse userA = registerUser("tracker-a@example.com");
        AuthResponse userB = registerUser("tracker-b@example.com");

        // 3. Create resume version & record click prompt + verify /go/{sourceId} redirect
        MvcResult rvRes = mockMvc.perform(post("/api/resume-versions")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Backend-v1\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        Map<String, Object> rvBody = objectMapper.readValue(
                rvRes.getResponse().getContentAsString(), new TypeReference<>() {});
        String resumeVersionId = rvBody.get("id").toString();

        mockMvc.perform(get("/api/go/{sourceId}", sourceId)
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://www.linkedin.com/jobs"));

        MvcResult promptsRes = mockMvc.perform(get("/api/applications/click-prompts")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> prompts = objectMapper.readValue(
                promptsRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(prompts).hasSize(1);
        String clickId = prompts.get(0).get("id").toString();

        // 4. User A creates an old (eligible >= 30 days) application with explicit null resumeVersionId and opt-in
        String oldDate = LocalDate.now().minusDays(45).toString();
        String payloadOld = """
            {
              "companyId": "%s",
              "roleId": "%s",
              "sourceId": "%s",
              "resumeVersionId": null,
              "appliedDate": "%s",
              "companyCategory": "FINTECH",
              "shareOptIn": true,
              "notes": "Applied via LinkedIn"
            }
            """.formatted(companyId, roleId, sourceId, oldDate);

        MvcResult createRes = mockMvc.perform(post("/api/applications")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadOld))
                .andExpect(status().isCreated())
                .andReturn();

        Map<String, String> createdBody = objectMapper.readValue(
                createRes.getResponse().getContentAsString(), new TypeReference<>() {});
        String appId = createdBody.get("id");
        assertThat(appId).isNotBlank();

        // Resolve click prompt linking to application
        mockMvc.perform(post("/api/applications/click-prompts/{clickId}/resolve", clickId)
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"APPLIED\",\"applicationId\":\"" + appId + "\"}"))
                .andExpect(status().isNoContent());

        // Duplicate submission on same day returns same ID (dedupe)
        MvcResult dupRes = mockMvc.perform(post("/api/applications")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadOld))
                .andExpect(status().isCreated())
                .andReturn();
        Map<String, String> dupBody = objectMapper.readValue(
                dupRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(dupBody.get("id")).isEqualTo(appId);

        // 5. User A creates a recent (< 30 days) application with resumeVersionId & ACKNOWLEDGED status
        String recentDate = LocalDate.now().minusDays(5).toString();
        String payloadRecent = """
            {
              "companyId": "%s",
              "roleId": "%s",
              "sourceId": "%s",
              "resumeVersionId": "%s",
              "companyCategory": "AI",
              "appliedDate": "%s"
            }
            """.formatted(companyId, roleId, sourceId, resumeVersionId, recentDate);
        MvcResult recentRes = mockMvc.perform(post("/api/applications")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadRecent))
                .andExpect(status().isCreated())
                .andReturn();
        String recentAppId = objectMapper.readValue(
                recentRes.getResponse().getContentAsString(), new TypeReference<Map<String, String>>() {}).get("id");

        mockMvc.perform(patch("/api/applications/{id}/status", recentAppId)
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACKNOWLEDGED\"}"))
                .andExpect(status().isNoContent());

        // Also create an old unresponded app to verify NO_RESPONSE scheduler
        String veryOldDate = LocalDate.now().minusDays(40).toString();
        String payloadVeryOld = """
            {
              "companyId": "%s",
              "roleId": "%s",
              "sourceId": "%s",
              "appliedDate": "%s"
            }
            """.formatted(companyId, roleId, sourceId, veryOldDate);
        String staleAppId = objectMapper.readValue(
                mockMvc.perform(post("/api/applications")
                                .header("Authorization", "Bearer " + userA.getAccessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payloadVeryOld))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString(),
                new TypeReference<Map<String, String>>() {}
        ).get("id");

        // 6. User B cannot see, update, or delete User A's application
        MvcResult bApps = mockMvc.perform(get("/api/applications")
                        .header("Authorization", "Bearer " + userB.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> bList = objectMapper.readValue(
                bApps.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(bList).isEmpty();

        mockMvc.perform(patch("/api/applications/{id}/status", appId)
                        .header("Authorization", "Bearer " + userB.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REPLIED\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/applications/{id}", appId)
                        .header("Authorization", "Bearer " + userB.getAccessToken()))
                .andExpect(status().isNotFound());

        // 7. Invalid status rejected with 400; valid status update succeeds
        mockMvc.perform(patch("/api/applications/{id}/status", appId)
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INVALID_STAGE\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/applications/{id}/status", appId)
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INTERVIEWING\"}"))
                .andExpect(status().isNoContent());

        // 8. Automated NO_RESPONSE scheduler marks staleAppId (40d old) as NO_RESPONSE, leaves recentAppId (5d) as ACKNOWLEDGED
        int markedCount = applicationService.markStaleApplicationsAsNoResponse(30);
        assertThat(markedCount).isGreaterThanOrEqualTo(1);
        String staleStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM job_application WHERE id = ?::uuid", String.class, staleAppId);
        assertThat(staleStatus).isEqualTo("NO_RESPONSE");
        String recentStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM job_application WHERE id = ?::uuid", String.class, recentAppId);
        assertThat(recentStatus).isEqualTo("ACKNOWLEDGED");

        // Delete staleAppId so metrics check matches 2 apps (1 eligible, 1 recent)
        mockMvc.perform(delete("/api/applications/{id}", staleAppId)
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isNoContent());

        // 9. Metrics verify 30-day rule, groupBy=site|category|resume, and opt-in k>=5 suppression
        List<SourceMetricDto> metrics = metricsService.getSourceMetrics(userA.getUser().getId());
        assertThat(metrics).hasSize(1);
        SourceMetricDto linkedin = metrics.get(0);
        assertThat(linkedin.sourceName()).isEqualTo("LinkedIn");
        assertThat(linkedin.totalApplications()).isEqualTo(2);
        assertThat(linkedin.eligibleApplications()).isEqualTo(1);
        assertThat(linkedin.responses()).isEqualTo(1);
        assertThat(linkedin.responseRate()).isEqualTo(100.0);
        assertThat(linkedin.notEnoughData()).isTrue();

        mockMvc.perform(get("/api/applications/metrics")
                        .param("groupBy", "category")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/applications/metrics")
                        .param("groupBy", "resume")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/applications/metrics")
                        .param("groupBy", "invalid")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isBadRequest());

        CompanyResponseStatsDto optInStats = metricsService.getCompanyOptInStats(java.util.UUID.fromString(companyId));
        assertThat(optInStats.suppressed()).isTrue();

        FunnelDto funnel = metricsService.getFunnel(userA.getUser().getId());
        assertThat(funnel.applied()).isEqualTo(2);
        assertThat(funnel.interviewing()).isEqualTo(1);

        // 10. Deleting User A's application removes it from aggregates
        mockMvc.perform(delete("/api/applications/{id}", appId)
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isNoContent());

        FunnelDto afterDelete = metricsService.getFunnel(userA.getUser().getId());
        assertThat(afterDelete.applied()).isEqualTo(1);
        assertThat(afterDelete.interviewing()).isEqualTo(0);

        // 11. Logging application by free-text companyName and roleName creates non-synthetic company & role
        MvcResult customAppRes = mockMvc.perform(post("/api/applications")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "companyName": "Stripe India",
                                  "roleName": "Platform Engineer",
                                  "sourceId": "%s",
                                  "appliedDate": "2026-10-05",
                                  "companyCategory": "FINTECH"
                                }
                                """.formatted(sourceId)))
                .andExpect(status().isCreated())
                .andReturn();
        Map<String, Object> customAppBody = objectMapper.readValue(
                customAppRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(customAppBody.get("id")).isNotNull();

        Integer customCompanyCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company WHERE canonical_name = 'Stripe India' AND is_synthetic = FALSE",
                Integer.class);
        assertThat(customCompanyCount).isEqualTo(1);
    }

    private AuthResponse registerUser(String email) throws Exception {
        RegisterRequest req = new RegisterRequest(email, "strongPassword123");
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), AuthResponse.class);
    }
}
