package com.careerdb.capture;

import com.careerdb.capture.EmailClassifierService.ClassifiedSignal;
import com.careerdb.capture.GmailApiClient.GmailMessageContent;
import com.careerdb.capture.GmailApiClient.GmailMessageMetadata;
import com.careerdb.capture.GmailApiClient.GmailMessagePage;
import com.careerdb.capture.GmailApiClient.OAuthTokens;
import com.careerdb.capture.TokenCryptoService.EncryptedPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Manages Gmail OAuth connection lifecycle, incremental sync, and full deletion of tokens and derived email data.
 */
@Service
public class GmailIntegrationService {

    private static final Logger log = LoggerFactory.getLogger(GmailIntegrationService.class);
    private static final String PROVIDER = "GMAIL";

    private final JdbcTemplate jdbcTemplate;
    private final TokenCryptoService cryptoService;
    private final GmailApiClient gmailApiClient;
    private final EmailClassifierService classifierService;
    private final ApplicationMatcherService matcherService;
    private final String clientId;
    private final String redirectUri;
    private final String scope;

    public GmailIntegrationService(
            JdbcTemplate jdbcTemplate,
            TokenCryptoService cryptoService,
            GmailApiClient gmailApiClient,
            EmailClassifierService classifierService,
            ApplicationMatcherService matcherService,
            @Value("${careerdb.capture.google-client-id:}") String clientId,
            @Value("${careerdb.capture.google-redirect-uri:http://localhost:8080/api/integrations/gmail/callback}") String redirectUri,
            @Value("${careerdb.capture.gmail-scope:https://www.googleapis.com/auth/gmail.readonly}") String scope
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.cryptoService = cryptoService;
        this.gmailApiClient = gmailApiClient;
        this.classifierService = classifierService;
        this.matcherService = matcherService;
        this.clientId = clientId;
        this.redirectUri = redirectUri;
        this.scope = scope;
    }

    public String buildAuthorizationUrl(UUID userId) {
        if (clientId == null || clientId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Google OAuth is not configured on this server (set GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET)."
            );
        }
        String statePayload = userId + ":" + Instant.now().getEpochSecond();
        String signedState = cryptoService.signState(statePayload);
        return UriComponentsBuilder.fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code")
                .queryParam("scope", scope)
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("state", signedState)
                .build()
                .encode()
                .toUriString();
    }

    @Transactional
    public UUID handleCallback(String code, String state) {
        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing authorization code");
        }
        UUID userId = parseAndValidateState(state);
        OAuthTokens tokens = gmailApiClient.exchangeAuthorizationCode(code);
        EncryptedPayload encrypted = cryptoService.encrypt(tokens.refreshToken());

        jdbcTemplate.update(
                """
                INSERT INTO email_connection (user_id, provider, encrypted_refresh_token, token_iv, scope, connected_at)
                VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT (user_id, provider)
                DO UPDATE SET
                    encrypted_refresh_token = EXCLUDED.encrypted_refresh_token,
                    token_iv = EXCLUDED.token_iv,
                    scope = EXCLUDED.scope,
                    connected_at = CURRENT_TIMESTAMP
                """,
                userId, PROVIDER, encrypted.ciphertext(), encrypted.iv(),
                tokens.scope() == null || tokens.scope().isBlank() ? scope : tokens.scope()
        );
        return userId;
    }

    public Map<String, Object> getStatus(UUID userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT provider, scope, connected_at, last_sync_at, auto_log_applications
                FROM email_connection
                WHERE user_id = ? AND provider = ?
                """,
                userId, PROVIDER
        );
        if (rows.isEmpty()) {
            return Map.of(
                    "connected", false,
                    "oauthConfigured", clientId != null && !clientId.isBlank()
            );
        }
        Map<String, Object> row = rows.get(0);
        Integer signalCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_signal WHERE user_id = ?",
                Integer.class, userId
        );
        return Map.of(
                "connected", true,
                "oauthConfigured", clientId != null && !clientId.isBlank(),
                "provider", row.get("provider"),
                "scope", row.get("scope"),
                "autoLogApplications", Boolean.TRUE.equals(row.get("auto_log_applications")),
                "connectedAt", String.valueOf(row.get("connected_at")),
                "lastSyncAt", row.get("last_sync_at") != null ? String.valueOf(row.get("last_sync_at")) : "",
                "signalCount", signalCount != null ? signalCount : 0
        );
    }

    @Transactional
    public void setAutoLogApplications(UUID userId, boolean autoLogApplications) {
        int updated = jdbcTemplate.update(
                "UPDATE email_connection SET auto_log_applications = ? WHERE user_id = ? AND provider = ?",
                autoLogApplications, userId, PROVIDER
        );
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Gmail is not connected for this user.");
        }
    }

    @Scheduled(fixedDelayString = "${careerdb.capture.gmail-sync-interval-ms:600000}", initialDelayString = "120000")
    public void scheduledSyncAllConnected() {
        List<UUID> connectedUsers = jdbcTemplate.queryForList(
                "SELECT user_id FROM email_connection WHERE provider = ?",
                UUID.class, PROVIDER
        );
        for (UUID uid : connectedUsers) {
            try {
                syncMessages(uid);
            } catch (Exception ex) {
                log.warn("Scheduled Gmail sync skipped/failed for user={}: {}", uid, ex.getMessage());
            }
        }
    }

    @Transactional
    public SyncResult syncMessages(UUID userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT encrypted_refresh_token, token_iv, sync_cursor, auto_log_applications
                FROM email_connection
                WHERE user_id = ? AND provider = ?
                """,
                userId, PROVIDER
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Gmail is not connected for this user.");
        }

        Map<String, Object> conn = rows.get(0);
        boolean autoLogNew = Boolean.TRUE.equals(conn.get("auto_log_applications"));
        String refreshToken = cryptoService.decrypt(
                (byte[]) conn.get("encrypted_refresh_token"),
                (byte[]) conn.get("token_iv")
        );
        String syncCursor = conn.get("sync_cursor") != null ? conn.get("sync_cursor").toString() : null;

        String accessToken = gmailApiClient.refreshAccessToken(refreshToken);
        GmailMessagePage page = gmailApiClient.listMessageIds(accessToken, syncCursor);

        int inspected = 0;
        int matched = 0;
        int queued = 0;

        for (String messageId : page.messageIds()) {
            GmailMessageMetadata meta = gmailApiClient.fetchMetadata(accessToken, messageId);
            if (!classifierService.passesStage0MetadataFilter(meta)) {
                continue;
            }
            inspected++;
            GmailMessageContent full = gmailApiClient.fetchFullContent(accessToken, messageId);
            ClassifiedSignal signal = classifierService.classify(full);
            ApplicationMatcherService.MatchOutcome outcome = matcherService.processEmailSignal(
                    userId, messageId, full.senderDomain(), full.receivedDate(), signal, autoLogNew
            );
            if (outcome.autoApplied()) {
                matched++;
            }
            if (outcome.queuedForReview()) {
                queued++;
            }
        }

        jdbcTemplate.update(
                """
                UPDATE email_connection
                SET last_sync_at = CURRENT_TIMESTAMP, sync_cursor = ?
                WHERE user_id = ? AND provider = ?
                """,
                page.nextSyncCursor(), userId, PROVIDER
        );

        return new SyncResult(page.messageIds().size(), inspected, matched, queued);
    }

    @Transactional
    public void disconnectAndDeleteAll(UUID userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT encrypted_refresh_token, token_iv
                FROM email_connection
                WHERE user_id = ? AND provider = ?
                """,
                userId, PROVIDER
        );
        if (!rows.isEmpty()) {
            try {
                String token = cryptoService.decrypt(
                        (byte[]) rows.get(0).get("encrypted_refresh_token"),
                        (byte[]) rows.get(0).get("token_iv")
                );
                gmailApiClient.revokeToken(token);
            } catch (Exception ignored) {
                // Local deletion still proceeds unconditionally.
            }
        }

        jdbcTemplate.update("DELETE FROM review_queue_item WHERE user_id = ? AND source_kind = 'EMAIL'", userId);
        jdbcTemplate.update("DELETE FROM email_signal WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM email_connection WHERE user_id = ? AND provider = ?", userId, PROVIDER);
    }

    private UUID parseAndValidateState(String state) {
        try {
            String decoded = cryptoService.verifyAndExtractState(state);
            String[] parts = decoded.split(":");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Malformed state parts");
            }
            long issuedAt = Long.parseLong(parts[1]);
            if (Math.abs(Instant.now().getEpochSecond() - issuedAt) > 900) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "OAuth state expired");
            }
            return UUID.fromString(parts[0]);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid OAuth state parameter");
        }
    }

    public record SyncResult(int fetchedMessages, int jobMessagesInspected, int autoUpdatedCount, int queuedForReviewCount) {}
}
