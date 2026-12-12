package com.careerdb;

import com.careerdb.auth.dto.AuthResponse;
import com.careerdb.auth.dto.RegisterRequest;
import com.careerdb.risk.ListingRuleEngine;
import com.careerdb.risk.ListingRuleEngine.RiskSignal;
import com.careerdb.risk.OnnxRiskScorer;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class Phase12ListingRiskTest {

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
    private ListingRuleEngine ruleEngine;

    @Autowired
    private OnnxRiskScorer onnxScorer;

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
    void testRuleEngineAndOnnxScorer() {
        String riskyText = """
                Urgent hiring Infosys!! Earn Rs 5,000 daily from home.
                Limited slots closing in 2 hours! Pay registration fee Rs 1,499 via UPI today.
                Send Aadhaar, PAN card, and bank passbook on WhatsApp wa.me/919999900000 or Telegram @hr_fast.
                Contact hr.infosys.team@gmail.com.
                """;
        List<RiskSignal> signals = ruleEngine.evaluate(
                riskyText, "Infosys", "recruiter@unrelated-xyz-portal.org", "https://apply-here-fast.biz/form");

        assertThat(signals).extracting(RiskSignal::code).contains(
                "PAYMENT_REQUEST",
                "EXCESSIVE_PII_UPFRONT",
                "MESSAGING_APP_ONLY",
                "FREE_MAIL_CONTACT",
                "DOMAIN_MISMATCH",
                "UNREALISTIC_PAY",
                "URGENCY_PRESSURE"
        );

        String legitText = """
                Software Engineer Backend at Acme Cloud. Build REST APIs in Java 21, Spring Boot, and PostgreSQL.
                2-4 years experience with relational databases, automated testing, and code reviews.
                Structured 3-round interview process. Apply on our official careers portal.
                """;
        List<RiskSignal> cleanSignals = ruleEngine.evaluate(legitText, "Acme Cloud", "talent@acmecloud.io", "https://boards.greenhouse.io/acmecloud");
        assertThat(cleanSignals).isEmpty();

        double riskyProb = onnxScorer.scoreProbability(riskyText);
        double legitProb = onnxScorer.scoreProbability(legitText);
        assertThat(riskyProb).isGreaterThan(0.65);
        assertThat(legitProb).isLessThan(0.45);
        assertThat(riskyProb).isGreaterThan(legitProb);
    }

    @Test
    void testListingCheckEndpointPrivacyAndUserIsolation() throws Exception {
        // 1. Unauthenticated access rejected
        mockMvc.perform(post("/api/listings/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingText\":\"Some role\"}"))
                .andExpect(status().isUnauthorized());

        AuthResponse userA = registerUser("risk-a@example.com");
        AuthResponse userB = registerUser("risk-b@example.com");

        // 2. Check high-risk listing -> returns HIGH + neutral explanation + stores hash only
        String sensitiveMarker = "UNIQUE_LISTING_BODY_MARKER_DO_NOT_PERSIST";
        MvcResult highRes = mockMvc.perform(post("/api/listings/check")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "listingText": "Urgent work from home role %s. Pay Rs 1,999 registration fee today via UPI and message Telegram @jobs_in.",
                                  "companyName": "Tata Consultancy",
                                  "contactEmail": "hr.tata@gmail.com"
                                }
                                """.formatted(sensitiveMarker)))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, Object> highBody = objectMapper.readValue(highRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(highBody.get("riskLevel")).isEqualTo("HIGH");
        assertThat(((Number) highBody.get("riskScore")).doubleValue()).isGreaterThanOrEqualTo(0.65);
        String explanation = String.valueOf(highBody.get("summaryExplanation")).toLowerCase();
        assertThat(explanation).doesNotContain("fake", "fraudulent", "scam");
        assertThat((List<?>) highBody.get("suggestedChecks")).isNotEmpty();

        // Raw text marker must NOT exist anywhere in listing_check table
        Integer markerCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM listing_check WHERE signals::text LIKE ?",
                Integer.class, "%" + sensitiveMarker + "%");
        assertThat(markerCount).isZero();

        // 3. Check legitimate listing -> LOW
        MvcResult lowRes = mockMvc.perform(post("/api/listings/check")
                        .header("Authorization", "Bearer " + userA.getAccessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "listingText": "Backend Software Engineer at Stripe. Build Java and PostgreSQL payment APIs with a standard three-stage technical interview.",
                                  "companyName": "Stripe",
                                  "contactEmail": "recruiting@stripe.com",
                                  "applyUrl": "https://stripe.com/jobs/listing/123"
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> lowBody = objectMapper.readValue(lowRes.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(lowBody.get("riskLevel")).isEqualTo("LOW");

        // 4. User A sees 2 history records; User B sees 0
        MvcResult histA = mockMvc.perform(get("/api/listings/history")
                        .header("Authorization", "Bearer " + userA.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> listA = objectMapper.readValue(histA.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(listA).hasSize(2);

        MvcResult histB = mockMvc.perform(get("/api/listings/history")
                        .header("Authorization", "Bearer " + userB.getAccessToken()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> listB = objectMapper.readValue(histB.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(listB).isEmpty();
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
