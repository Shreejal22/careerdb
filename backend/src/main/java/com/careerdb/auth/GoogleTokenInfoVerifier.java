package com.careerdb.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Validates ID tokens with Google's tokeninfo endpoint, which checks the signature and expiry. */
@Component
public class GoogleTokenInfoVerifier implements GoogleIdTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleTokenInfoVerifier.class);
    private static final String TOKEN_INFO_URL = "https://oauth2.googleapis.com/tokeninfo?id_token={token}";
    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");

    private final RestClient restClient = RestClient.create();
    private final String clientId;

    public GoogleTokenInfoVerifier(@Value("${careerdb.capture.google-client-id:}") String clientId) {
        this.clientId = clientId;
    }

    @Override
    public boolean isConfigured() {
        return clientId != null && !clientId.isBlank();
    }

    @Override
    public String clientId() {
        return clientId;
    }

    @Override
    public Optional<GoogleIdentity> verify(String idToken) {
        if (!isConfigured() || idToken == null || idToken.isBlank()) {
            return Optional.empty();
        }
        try {
            Map<?, ?> claims = restClient.get().uri(TOKEN_INFO_URL, idToken).retrieve().body(Map.class);
            if (claims == null
                    || !clientId.equals(claims.get("aud"))
                    || !ISSUERS.contains(String.valueOf(claims.get("iss")))
                    || !"true".equals(String.valueOf(claims.get("email_verified")))
                    || claims.get("sub") == null
                    || claims.get("email") == null) {
                return Optional.empty();
            }
            return Optional.of(new GoogleIdentity(String.valueOf(claims.get("sub")), String.valueOf(claims.get("email"))));
        } catch (RestClientException e) {
            log.info("Google ID token rejected: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
