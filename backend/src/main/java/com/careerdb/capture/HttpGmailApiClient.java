package com.careerdb.capture;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * HTTP implementation of GmailApiClient backed by Google OAuth2 and Gmail REST v1 endpoints.
 */
@Component
public class HttpGmailApiClient implements GmailApiClient {

    private static final Logger log = LoggerFactory.getLogger(HttpGmailApiClient.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final String configuredScope;

    public HttpGmailApiClient(
            @Value("${careerdb.capture.google-client-id:}") String clientId,
            @Value("${careerdb.capture.google-client-secret:}") String clientSecret,
            @Value("${careerdb.capture.google-redirect-uri:http://localhost:8080/api/integrations/gmail/callback}") String redirectUri,
            @Value("${careerdb.capture.gmail-scope:https://www.googleapis.com/auth/gmail.readonly}") String configuredScope
    ) {
        this.restClient = RestClient.create();
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
        this.configuredScope = configuredScope;
    }

    @Override
    public OAuthTokens exchangeAuthorizationCode(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("grant_type", "authorization_code");

        String raw = restClient.post()
                .uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);

        try {
            JsonNode json = objectMapper.readTree(raw);
            String refreshToken = json.path("refresh_token").asText("");
            String accessToken = json.path("access_token").asText("");
            String scope = json.path("scope").asText(configuredScope);
            if (refreshToken.isBlank()) {
                refreshToken = accessToken;
            }
            return new OAuthTokens(refreshToken, accessToken, scope);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse Google OAuth token response", ex);
        }
    }

    @Override
    public String refreshAccessToken(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("refresh_token", refreshToken);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("grant_type", "refresh_token");

        String raw = restClient.post()
                .uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);

        try {
            JsonNode json = objectMapper.readTree(raw);
            return json.path("access_token").asText("");
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to refresh Google access token", ex);
        }
    }

    @Override
    public GmailMessagePage listMessageIds(String accessToken, String syncCursor) {
        String uri = "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=50";
        if (syncCursor != null && !syncCursor.isBlank()) {
            uri += "&q=" + "after:" + syncCursor;
        }
        String raw = restClient.get()
                .uri(uri)
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(String.class);

        try {
            JsonNode json = objectMapper.readTree(raw);
            List<String> ids = new ArrayList<>();
            for (JsonNode msg : json.path("messages")) {
                String id = msg.path("id").asText("");
                if (!id.isBlank()) {
                    ids.add(id);
                }
            }
            String nextCursor = String.valueOf(Instant.now().getEpochSecond());
            return new GmailMessagePage(ids, nextCursor);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse Gmail message list", ex);
        }
    }

    @Override
    public GmailMessageMetadata fetchMetadata(String accessToken, String messageId) {
        String uri = "https://gmail.googleapis.com/gmail/v1/users/me/messages/" + messageId
                + "?format=metadata&metadataHeaders=From&metadataHeaders=Subject";
        String raw = restClient.get()
                .uri(uri)
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(String.class);
        try {
            JsonNode json = objectMapper.readTree(raw);
            String from = extractHeader(json, "From");
            String subject = extractHeader(json, "Subject");
            String senderEmail = extractEmailAddress(from);
            String senderDomain = extractDomain(senderEmail);
            LocalDate received = parseInternalDate(json.path("internalDate").asLong(0L));
            return new GmailMessageMetadata(messageId, senderEmail, senderDomain, subject, received);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to fetch Gmail metadata for " + messageId, ex);
        }
    }

    @Override
    public GmailMessageContent fetchFullContent(String accessToken, String messageId) {
        String uri = "https://gmail.googleapis.com/gmail/v1/users/me/messages/" + messageId + "?format=full";
        String raw = restClient.get()
                .uri(uri)
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(String.class);
        try {
            JsonNode json = objectMapper.readTree(raw);
            String from = extractHeader(json, "From");
            String subject = extractHeader(json, "Subject");
            String senderEmail = extractEmailAddress(from);
            String senderDomain = extractDomain(senderEmail);
            LocalDate received = parseInternalDate(json.path("internalDate").asLong(0L));
            String body = extractBodyText(json.path("payload"), json.path("snippet").asText(""));
            return new GmailMessageContent(messageId, senderEmail, senderDomain, subject, body, received);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to fetch Gmail content for " + messageId, ex);
        }
    }

    @Override
    public void revokeToken(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            restClient.post()
                    .uri("https://oauth2.googleapis.com/revoke?token=" + token)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Best-effort Google token revocation failed: {}", ex.getMessage());
        }
    }

    private static String extractHeader(JsonNode msg, String headerName) {
        for (JsonNode h : msg.path("payload").path("headers")) {
            if (headerName.equalsIgnoreCase(h.path("name").asText(""))) {
                return h.path("value").asText("");
            }
        }
        return "";
    }

    private static String extractBodyText(JsonNode payload, String fallbackSnippet) {
        String data = payload.path("body").path("data").asText("");
        if (!data.isBlank()) {
            return new String(Base64.getUrlDecoder().decode(data), StandardCharsets.UTF_8);
        }
        for (JsonNode part : payload.path("parts")) {
            if ("text/plain".equalsIgnoreCase(part.path("mimeType").asText(""))) {
                String pData = part.path("body").path("data").asText("");
                if (!pData.isBlank()) {
                    return new String(Base64.getUrlDecoder().decode(pData), StandardCharsets.UTF_8);
                }
            }
        }
        return fallbackSnippet != null ? fallbackSnippet : "";
    }

    private static String extractEmailAddress(String rawFrom) {
        if (rawFrom == null) return "";
        int lt = rawFrom.indexOf('<');
        int gt = rawFrom.indexOf('>');
        if (lt >= 0 && gt > lt) {
            return rawFrom.substring(lt + 1, gt).trim().toLowerCase(Locale.ROOT);
        }
        return rawFrom.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractDomain(String email) {
        int at = email.indexOf('@');
        return at >= 0 && at + 1 < email.length() ? email.substring(at + 1) : "";
    }

    private static LocalDate parseInternalDate(long epochMillis) {
        if (epochMillis <= 0L) {
            return LocalDate.now();
        }
        return Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC).toLocalDate();
    }
}
