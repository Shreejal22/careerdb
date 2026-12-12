package com.careerdb;

import com.careerdb.auth.GoogleIdTokenVerifier;
import com.careerdb.auth.dto.AuthResponse;
import com.careerdb.auth.dto.RegisterRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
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

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles({"test"})
@Testcontainers
class GoogleAuthIntegrationTest {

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

    @MockitoBean
    private GoogleIdTokenVerifier googleVerifier;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        when(googleVerifier.isConfigured()).thenReturn(true);
        when(googleVerifier.clientId()).thenReturn("test-client.apps.googleusercontent.com");
        when(googleVerifier.verify(anyString())).thenReturn(Optional.empty());
    }

    @Test
    void googleSignInCreatesAccountAndSignsInAgain() throws Exception {
        when(googleVerifier.verify("good-token"))
                .thenReturn(Optional.of(new GoogleIdTokenVerifier.GoogleIdentity("sub-new", "New.User@Gmail.com")));

        mockMvc.perform(get("/api/auth/google/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.clientId").value("test-client.apps.googleusercontent.com"));

        AuthResponse first = googleLogin("good-token");
        assertThat(first.getUser().getEmail()).isEqualTo("new.user@gmail.com");
        assertThat(first.getUser().isEmailVerified()).isTrue();

        AuthResponse second = googleLogin("good-token");
        assertThat(second.getUser().getId()).isEqualTo(first.getUser().getId());

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + second.getAccessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("new.user@gmail.com"));

        // Google-only accounts have no password
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new.user@gmail.com\",\"password\":\"anything123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void googleSignInLinksExistingAccountAndDropsUnverifiedPassword() throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("linked@example.com", "password123"))))
                .andExpect(status().isCreated())
                .andReturn();
        AuthResponse registered = objectMapper.readValue(reg.getResponse().getContentAsString(), AuthResponse.class);

        when(googleVerifier.verify("link-token"))
                .thenReturn(Optional.of(new GoogleIdTokenVerifier.GoogleIdentity("sub-linked", "linked@example.com")));
        AuthResponse viaGoogle = googleLogin("link-token");
        assertThat(viaGoogle.getUser().getId()).isEqualTo(registered.getUser().getId());

        // The unverified password could have been set by someone else, so linking removes it
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"linked@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void differentGoogleAccountCannotTakeOverLinkedEmail() throws Exception {
        when(googleVerifier.verify("owner-token"))
                .thenReturn(Optional.of(new GoogleIdTokenVerifier.GoogleIdentity("sub-owner", "reassigned@example.com")));
        googleLogin("owner-token");

        when(googleVerifier.verify("new-holder-token"))
                .thenReturn(Optional.of(new GoogleIdTokenVerifier.GoogleIdentity("sub-new-holder", "reassigned@example.com")));
        mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"new-holder-token\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidGoogleTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"forged\"}"))
                .andExpect(status().isUnauthorized());
    }

    private AuthResponse googleLogin(String credential) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"" + credential + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), AuthResponse.class);
    }
}
