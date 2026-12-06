package com.careerdb;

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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles({"test", "generate"})
@Testcontainers
class SearchAndAnalyticsIntegrationTest {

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

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void testTypoTolerantAndAliasCompanySearch() throws Exception {
        // 1. Typo search ("Meridain" -> "Meridian Infotech" in top 3)
        MvcResult typoRes = mockMvc.perform(get("/api/search").param("q", "Meridain"))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> typoResults = objectMapper.readValue(
                typoRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(typoResults).isNotEmpty();
        assertThat(typoResults.stream().limit(3).map(r -> (String) r.get("canonical_name")))
                .contains("Meridian Infotech");

        // 2. Alias search ("Meridian IT" -> resolves specifically to Meridian Infotech, not Aranya Technologies)
        MvcResult aliasRes = mockMvc.perform(get("/api/search").param("q", "Meridian IT"))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> aliasResults = objectMapper.readValue(
                aliasRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(aliasResults).isNotEmpty();
        assertThat(aliasResults.get(0).get("canonical_name")).isEqualTo("Meridian Infotech");
        assertThat(aliasResults.stream().map(r -> (String) r.get("canonical_name")))
                .doesNotContain("Aranya Technologies");

        // 3. Suffix-only query returns empty list
        MvcResult emptyRes = mockMvc.perform(get("/api/search").param("q", "Pvt Ltd"))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> emptyResults = objectMapper.readValue(
                emptyRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(emptyResults).isEmpty();
    }

    @Test
    void testRoleSearchAndValidation() throws Exception {
        MvcResult roleRes = mockMvc.perform(get("/api/search")
                        .param("q", "Senior Enginer")
                        .param("type", "role"))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> roleResults = objectMapper.readValue(
                roleRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(roleResults).isNotEmpty();
        assertThat(roleResults.get(0).get("canonical_name")).isEqualTo("Senior Engineer");

        mockMvc.perform(get("/api/search")
                        .param("q", "Meridian")
                        .param("type", "invalid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testCompanyDetailAndAnalyticsWithKAnonymity() throws Exception {
        String exodusId = jdbcTemplate.queryForObject(
                "SELECT id::text FROM company WHERE canonical_name = 'Aranya Technologies'",
                String.class
        );
        assertThat(exodusId).isNotNull();

        // Company detail endpoint
        MvcResult companyRes = mockMvc.perform(get("/api/companies/{id}", exodusId))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> companyBody = objectMapper.readValue(
                companyRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(companyBody.get("canonicalName")).isEqualTo("Aranya Technologies");

        mockMvc.perform(get("/api/companies/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());

        // Headcount endpoint enforces k=5 suppression on low-headcount months
        MvcResult hcRes = mockMvc.perform(get("/api/analytics/companies/{id}/headcount", exodusId))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> hcRows = objectMapper.readValue(
                hcRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(hcRows).isNotEmpty();
        for (Map<String, Object> row : hcRows) {
            boolean suppressed = Boolean.TRUE.equals(row.get("suppressed"));
            Object count = row.get("headcount");
            if (suppressed) {
                assertThat(count).isNull();
            } else {
                assertThat(((Number) count).longValue()).isGreaterThanOrEqualTo(5L);
            }
        }

        // Hires-exits endpoint
        mockMvc.perform(get("/api/analytics/companies/{id}/hires-exits", exodusId))
                .andExpect(status().isOk());

        // Alumni-flow endpoint enforces transitions >= 5
        MvcResult alumniRes = mockMvc.perform(get("/api/analytics/companies/{id}/alumni-flow", exodusId))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> alumniRows = objectMapper.readValue(
                alumniRes.getResponse().getContentAsString(), new TypeReference<>() {});
        for (Map<String, Object> row : alumniRows) {
            assertThat(((Number) row.get("transitions")).longValue()).isGreaterThanOrEqualTo(5L);
        }

        // Tenure-boomerang endpoint
        MvcResult tenureRes = mockMvc.perform(get("/api/analytics/companies/{id}/tenure-boomerang", exodusId))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> tenureBody = objectMapper.readValue(
                tenureRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(tenureBody).containsKeys("sample_size", "tenure_suppressed", "boomerang_suppressed");
    }

    @Test
    void testProtectedAndAdminRouteSecurity() throws Exception {
        // Unauthenticated request to non-public route returns 401
        mockMvc.perform(get("/api/admin/review-queue"))
                .andExpect(status().isUnauthorized());

        // Register regular USER and verify admin route returns 403
        RegisterRequest req = new RegisterRequest("user-sec@example.com", "strongPassword123");
        MvcResult reg = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        AuthResponse auth = objectMapper.readValue(reg.getResponse().getContentAsString(), AuthResponse.class);

        mockMvc.perform(get("/api/admin/review-queue")
                        .header("Authorization", "Bearer " + auth.getAccessToken()))
                .andExpect(status().isForbidden());
    }
}
