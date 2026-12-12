package com.careerdb;

import com.careerdb.application.ApplicationMetricsService;
import com.careerdb.application.dto.SourceMetricDto;
import com.careerdb.auth.dto.AuthResponse;
import com.careerdb.auth.dto.RegisterRequest;
import com.careerdb.capture.GmailApiClient;
import com.careerdb.capture.GmailApiClient.GmailMessageContent;
import com.careerdb.capture.GmailApiClient.GmailMessageMetadata;
import com.careerdb.capture.GmailApiClient.GmailMessagePage;
import com.careerdb.capture.GmailApiClient.OAuthTokens;
import com.careerdb.capture.TokenCryptoService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class Phase11AutomaticCaptureTest {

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
    private TokenCryptoService tokenCryptoService;

    @Autowired
    private ApplicationMetricsService metricsService;

    @MockitoBean
    private GmailApiClient gmailApiClient;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void testGmailConnectSyncReviewDeleteAndScopedExtensionTokens() throws Exception {
        // 1. AES-GCM encryption roundtrip uses random IV and hides plaintext
        TokenCryptoService.EncryptedPayload encA = tokenCryptoService.encrypt("secret-refresh-token-123");
        TokenCryptoService.EncryptedPayload encB = tokenCryptoService.encrypt("secret-refresh-token-123");
        assertThat(encA.iv()).isNotEqualTo(encB.iv());
        assertThat(encA.ciphertext()).isNotEqualTo("secret-refresh-token-123".getBytes(StandardCharsets.UTF_8));
        assertThat(tokenCryptoService.decrypt(encA.ciphertext(), encA.iv())).isEqualTo("secret-refresh-token-123");

        AuthResponse userA = registerUser("capture-a@example.com");
        AuthResponse userB = registerUser("capture-b@example.com");

        String sourceId = jdbcTemplate.queryForObject(
                "SELECT id::text FROM job_source WHERE name = 'LinkedIn'", String.class);

        // Create two existing eligible applications (> 30 days old) for matching tests
        LocalDate appliedDate = LocalDate.now().minusDays(40);
        String ackAppId = createApplication(userA.getAccessToken(), "Acme Cloud", "Backend Engineer", sourceId, appliedDate);
        String interviewAppId = createApplication(userA.getAccessToken(), "NovaGrid", "Data Engineer", sourceId, appliedDate);

        // 2. Connect Gmail via callback with signed state
        String signedState = tokenCryptoService.signState(userA.getUser().getId() + ":" + (System.currentTimeMillis() / 1000));
        when(gmailApiClient.exchangeAuthorizationCode("auth-code-1"))
                .thenReturn(new OAuthTokens("raw-refresh-secret", "access-tok-1", "https://www.googleapis.com/auth/gmail.readonly"));

        mockMvc.perform(get("/api/integrations/gmail/callback")
                        .param("code", "auth-code-1")
                        .param("state", signedState)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        byte[] storedCipher = jdbcTemplate.queryForObject(
                "SELECT encrypted_refresh_token FROM email_connection WHERE user_id = ?",
                byte[].class, userA.getUser().getId());
        assertThat(new String(storedCipher, StandardCharsets.UTF_8)).doesNotContain("raw-refresh-secret");

        // 3. Mock Gmail sync with:
        //    - msg-otp: OTP email -> filtered out at Stage 0, body never fetched
        //    - msg-ack: Auto-receipt for Acme Cloud -> ACKNOWLEDGED (does NOT count as response!)
        //    - msg-int: Interview invite for NovaGrid -> INTERVIEWING (counts as response!)
        //    - msg-new: Unmatched applied confirmation for PeakData -> queued for review
        when(gmailApiClient.refreshAccessToken("raw-refresh-secret")).thenReturn("access-tok-2");
        when(gmailApiClient.listMessageIds(eq("access-tok-2"), any()))
                .thenReturn(new GmailMessagePage(List.of("msg-otp", "msg-ack", "msg-int", "msg-new"), "cursor-2"));

        when(gmailApiClient.fetchMetadata("access-tok-2", "msg-otp"))
                .thenReturn(new GmailMessageMetadata("msg-otp", "noreply@zomato.com", "zomato.com", "Your OTP code is 123456", LocalDate.now()));
        when(gmailApiClient.fetchMetadata("access-tok-2", "msg-ack"))
                .thenReturn(new GmailMessageMetadata("msg-ack", "no-reply@greenhouse.io", "greenhouse.io", "Thank you for applying to Acme Cloud", LocalDate.now().minusDays(2)));
        when(gmailApiClient.fetchMetadata("access-tok-2", "msg-int"))
                .thenReturn(new GmailMessageMetadata("msg-int", "talent@novagrid.com", "novagrid.com", "Interview invitation for Data Engineer at NovaGrid", LocalDate.now().minusDays(1)));
        when(gmailApiClient.fetchMetadata("access-tok-2", "msg-new"))
                .thenReturn(new GmailMessageMetadata("msg-new", "jobs@lever.co", "lever.co", "Your application to PeakData was submitted", LocalDate.now()));

        when(gmailApiClient.fetchFullContent("access-tok-2", "msg-ack"))
                .thenReturn(new GmailMessageContent("msg-ack", "no-reply@greenhouse.io", "greenhouse.io",
                        "Thank you for applying to Acme Cloud", "We have received your application for Backend Engineer.", LocalDate.now().minusDays(2)));
        when(gmailApiClient.fetchFullContent("access-tok-2", "msg-int"))
                .thenReturn(new GmailMessageContent("msg-int", "talent@novagrid.com", "novagrid.com",
                        "Interview invitation for Data Engineer at NovaGrid", "We would like to invite you to interview with NovaGrid.", LocalDate.now().minusDays(1)));
        when(gmailApiClient.fetchFullContent("access-tok-2", "msg-new"))
                .thenReturn(new GmailMessageContent("msg-new", "jobs@lever.co", "lever.co",
                        "Your application to PeakData was submitted", "Your application to PeakData for Platform Engineer was submitted.", LocalDate.now()));

        MvcResult syncRes = mockMvc.perform(post("/api/integrations/gmail/sync")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> syncBody = objectMapper.readValue(syncRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(syncBody.get("fetchedMessages")).isEqualTo(4);
        assertThat(syncBody.get("jobMessagesInspected")).isEqualTo(3);
        assertThat(syncBody.get("autoUpdatedCount")).isEqualTo(2);
        assertThat(syncBody.get("queuedForReviewCount")).isEqualTo(1);

        verify(gmailApiClient, never()).fetchFullContent("access-tok-2", "msg-otp");

        String ackStatus = jdbcTemplate.queryForObject("SELECT status FROM job_application WHERE id = ?::uuid", String.class, ackAppId);
        String intStatus = jdbcTemplate.queryForObject("SELECT status FROM job_application WHERE id = ?::uuid", String.class, interviewAppId);
        assertThat(ackStatus).isEqualTo("ACKNOWLEDGED");
        assertThat(intStatus).isEqualTo("INTERVIEWING");

        // ACKNOWLEDGED does not count as a reply; INTERVIEWING counts (1 of 2 eligible = 50.0%)
        List<SourceMetricDto> metrics = metricsService.getSourceMetrics(userA.getUser().getId(), LocalDate.now(), 30, 30);
        assertThat(metrics).hasSize(1);
        assertThat(metrics.get(0).eligibleApplications()).isEqualTo(2);
        assertThat(metrics.get(0).responses()).isEqualTo(1);

        // 4. Review queue has PeakData pending item; User B cannot see or resolve User A's review item
        MvcResult queueRes = mockMvc.perform(get("/api/applications/review")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> reviewItems = objectMapper.readValue(queueRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(reviewItems).hasSize(1);
        String reviewId = reviewItems.get(0).get("id").toString();

        mockMvc.perform(post("/api/applications/review/{id}/resolve", reviewId)
                        .header("Authorization", "Bearer " + userB.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"APPROVED\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/applications/review/{id}/resolve", reviewId)
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"APPROVED\"}"))
                .andExpect(status().isNoContent());

        // 4b. Enabling autoLogApplications directly creates applications from high-confidence confirmations
        mockMvc.perform(patch("/api/integrations/gmail/preferences")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoLogApplications\":true}"))
                .andExpect(status().isOk());

        when(gmailApiClient.listMessageIds(eq("access-tok-2"), any()))
                .thenReturn(new GmailMessagePage(List.of("msg-autolog"), "cursor-3"));
        when(gmailApiClient.fetchMetadata("access-tok-2", "msg-autolog"))
                .thenReturn(new GmailMessageMetadata("msg-autolog", "jobs@greenhouse.io", "greenhouse.io",
                        "Thank you for applying to Razorpay", LocalDate.now()));
        when(gmailApiClient.fetchFullContent("access-tok-2", "msg-autolog"))
                .thenReturn(new GmailMessageContent("msg-autolog", "jobs@greenhouse.io", "greenhouse.io",
                        "Thank you for applying to Razorpay",
                        "Thank you for applying to Razorpay for the Payments Engineer role.", LocalDate.now()));

        MvcResult autoSyncRes = mockMvc.perform(post("/api/integrations/gmail/sync")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> autoSyncBody = objectMapper.readValue(
                autoSyncRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(autoSyncBody.get("autoUpdatedCount")).isEqualTo(1);
        assertThat(autoSyncBody.get("queuedForReviewCount")).isEqualTo(0);

        Integer autoLoggedRazorpay = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM job_application ja
                JOIN company c ON c.id = ja.company_id
                WHERE ja.user_id = ? AND LOWER(c.canonical_name) = 'razorpay'
                """,
                Integer.class, userA.getUser().getId());
        assertThat(autoLoggedRazorpay).isEqualTo(1);

        // 5. Disconnect Gmail deletes connection, email_signal, and email review items
        mockMvc.perform(delete("/api/integrations/gmail")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isNoContent());
        verify(gmailApiClient).revokeToken("raw-refresh-secret");

        Integer remainingSignals = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_signal WHERE user_id = ?", Integer.class, userA.getUser().getId());
        Integer remainingConn = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_connection WHERE user_id = ?", Integer.class, userA.getUser().getId());
        assertThat(remainingSignals).isZero();
        assertThat(remainingConn).isZero();

        // 6. Scoped extension token: allowed on POST /api/applications/ingest ONLY, 403 elsewhere
        MvcResult extTokRes = mockMvc.perform(post("/api/extension/token")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Chrome Test\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        Map<String, Object> extTokBody = objectMapper.readValue(extTokRes.getResponse().getContentAsString(), new TypeReference<>() {});
        String extToken = extTokBody.get("token").toString();
        assertThat(extToken).startsWith("cdbx_");

        mockMvc.perform(get("/api/applications")
                        .header("Authorization", "Bearer " + extToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "site": "Greenhouse",
                                  "company": "Stripe",
                                  "role": "Software Engineer",
                                  "url": "https://boards.greenhouse.io/stripe/jobs/123?gh_jid=999",
                                  "timestamp": "2026-10-15T12:00:00Z"
                                }
                                """))
                .andExpect(status().isCreated());

        // Revoke token -> subsequent ingest returns 401
        mockMvc.perform(delete("/api/extension/token")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"site\":\"Greenhouse\",\"company\":\"Stripe\",\"role\":\"SWE\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void extensionFirstCaptureIsNotDuplicatedByRetriesOrGmailFallback() throws Exception {
        AuthResponse user = registerUser("dedupe@example.com");
        String userId = user.getUser().getId().toString();

        MvcResult extTokRes = mockMvc.perform(post("/api/extension/token")
                        .header("Authorization", "Bearer " + user.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Dedupe\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String extToken = objectMapper.readValue(extTokRes.getResponse().getContentAsString(),
                new TypeReference<Map<String, Object>>() {}).get("token").toString();

        String ingestBody = """
                {"site":"Internshala","company":"Acme Labs","role":"Python Development Intern",
                 "url":"https://internshala.com/internship/detail/python-123","timestamp":"%sT10:00:00Z"}
                """.formatted(LocalDate.now());

        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody))
                .andExpect(status().isCreated());

        // Extension re-fires (SPA re-render / reload of thank-you page) -> DUPLICATE, no new row
        MvcResult dupRes = mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody.replace("Python Development Intern", "Python Development")))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(dupRes.getResponse().getContentAsString()).contains("DUPLICATE");

        // Gmail fallback: receipt email with differently-worded role attaches to the extension row
        String signedState = tokenCryptoService.signState(userId + ":" + (System.currentTimeMillis() / 1000));
        when(gmailApiClient.exchangeAuthorizationCode("auth-code-dedupe"))
                .thenReturn(new OAuthTokens("dedupe-refresh", "dedupe-access", "https://www.googleapis.com/auth/gmail.readonly"));
        mockMvc.perform(get("/api/integrations/gmail/callback")
                        .param("code", "auth-code-dedupe")
                        .param("state", signedState)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/integrations/gmail/preferences")
                        .header("Authorization", "Bearer " + user.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoLogApplications\":true}"))
                .andExpect(status().isOk());

        when(gmailApiClient.refreshAccessToken("dedupe-refresh")).thenReturn("dedupe-access-2");
        when(gmailApiClient.listMessageIds(eq("dedupe-access-2"), any()))
                .thenReturn(new GmailMessagePage(List.of("msg-dedupe", "msg-other-role"), "cursor-d"));
        when(gmailApiClient.fetchMetadata("dedupe-access-2", "msg-dedupe"))
                .thenReturn(new GmailMessageMetadata("msg-dedupe", "jobs@lever.co", "lever.co",
                        "Your application to Acme Labs was submitted", LocalDate.now()));
        when(gmailApiClient.fetchFullContent("dedupe-access-2", "msg-dedupe"))
                .thenReturn(new GmailMessageContent("msg-dedupe", "jobs@lever.co", "lever.co",
                        "Your application to Acme Labs was submitted",
                        "Your application to Acme Labs for Python Developer Intern was submitted.", LocalDate.now()));
        // Receipt for a different role at the same company must not merge into the extension row
        when(gmailApiClient.fetchMetadata("dedupe-access-2", "msg-other-role"))
                .thenReturn(new GmailMessageMetadata("msg-other-role", "jobs@lever.co", "lever.co",
                        "Your application to Acme Labs was submitted", LocalDate.now()));
        when(gmailApiClient.fetchFullContent("dedupe-access-2", "msg-other-role"))
                .thenReturn(new GmailMessageContent("msg-other-role", "jobs@lever.co", "lever.co",
                        "Your application to Acme Labs was submitted",
                        "Your application to Acme Labs for Data Analyst was submitted.", LocalDate.now()));

        MvcResult syncRes = mockMvc.perform(post("/api/integrations/gmail/sync")
                        .header("Authorization", "Bearer " + user.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> syncBody = objectMapper.readValue(syncRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(syncBody.get("queuedForReviewCount")).isEqualTo(1);

        Integer apps = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM job_application WHERE user_id = ?::uuid", Integer.class, userId);
        Integer pendingReview = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_queue_item WHERE user_id = ?::uuid AND status = 'PENDING'", Integer.class, userId);
        Integer linkedSignals = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_signal WHERE user_id = ?::uuid AND matched_application_id IS NOT NULL AND needs_review = FALSE",
                Integer.class, userId);
        String source = jdbcTemplate.queryForObject(
                "SELECT js.name FROM job_application ja JOIN job_source js ON js.id = ja.source_id WHERE ja.user_id = ?::uuid",
                String.class, userId);
        assertThat(apps).isEqualTo(1);
        assertThat(pendingReview).isEqualTo(1);
        assertThat(linkedSignals).isEqualTo(1);
        assertThat(source).isEqualTo("Internshala");

        // A different role at the same company sharing only a generic word is a new application
        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody.replace("Python Development Intern", "Data Engineering Intern")))
                .andExpect(status().isCreated());
        Integer appsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM job_application WHERE user_id = ?::uuid", Integer.class, userId);
        assertThat(appsAfter).isEqualTo(2);

        // Punctuation-only variant of an existing title is the same application
        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody.replace("Python Development Intern", "Data-Engineering Intern")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE"));
        Integer appsFinal = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM job_application WHERE user_id = ?::uuid", Integer.class, userId);
        assertThat(appsFinal).isEqualTo(2);

        // "+" and "#" are significant: C++ and C# roles are distinct applications
        for (String role : List.of("C++ Developer", "C# Developer")) {
            mockMvc.perform(post("/api/applications/ingest")
                            .header("Authorization", "Bearer " + extToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(ingestBody.replace("Python Development Intern", role)))
                    .andExpect(status().isCreated());
        }

        // Requisition "#" is not significant
        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody.replace("Python Development Intern", "Platform Engineer #1234")))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody.replace("Python Development Intern", "Platform Engineer 1234")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE"));
        mockMvc.perform(post("/api/applications/ingest")
                        .header("Authorization", "Bearer " + extToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ingestBody.replace("Python Development Intern", "Platform Engineer 12345")))
                .andExpect(status().isCreated());
    }

    private String createApplication(String token, String company, String role, String sourceId, LocalDate date) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/applications")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "companyName": "%s",
                                  "roleName": "%s",
                                  "sourceId": "%s",
                                  "appliedDate": "%s",
                                  "companyCategory": "PRODUCT"
                                }
                                """.formatted(company, role, sourceId, date)))
                .andExpect(status().isCreated())
                .andReturn();
        Map<String, Object> body = objectMapper.readValue(res.getResponse().getContentAsString(), new TypeReference<>() {});
        return body.get("id").toString();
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
