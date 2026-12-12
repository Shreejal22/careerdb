package com.careerdb.capture;

import java.time.LocalDate;
import java.util.List;

/**
 * Abstraction over Google OAuth2 and Gmail REST APIs to allow deterministic testing with mocked responses.
 */
public interface GmailApiClient {

    OAuthTokens exchangeAuthorizationCode(String code);

    String refreshAccessToken(String refreshToken);

    GmailMessagePage listMessageIds(String accessToken, String syncCursor);

    GmailMessageMetadata fetchMetadata(String accessToken, String messageId);

    GmailMessageContent fetchFullContent(String accessToken, String messageId);

    void revokeToken(String token);

    record OAuthTokens(String refreshToken, String accessToken, String scope) {}

    record GmailMessagePage(List<String> messageIds, String nextSyncCursor) {}

    record GmailMessageMetadata(
            String messageId,
            String senderEmail,
            String senderDomain,
            String subject,
            LocalDate receivedDate
    ) {}

    record GmailMessageContent(
            String messageId,
            String senderEmail,
            String senderDomain,
            String subject,
            String bodyText,
            LocalDate receivedDate
    ) {}
}
