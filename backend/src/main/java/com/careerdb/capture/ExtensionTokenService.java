package com.careerdb.capture;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Issues, validates, lists, and revokes scoped browser-extension ingest tokens.
 */
@Service
public class ExtensionTokenService {

    public static final String TOKEN_PREFIX = "cdbx_";

    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    public ExtensionTokenService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public CreatedToken issueToken(UUID userId, String label) {
        byte[] raw = new byte[24];
        secureRandom.nextBytes(raw);
        String plaintext = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String tokenHash = TokenCryptoService.sha256Hex(plaintext);
        String cleanLabel = (label == null || label.isBlank()) ? "Browser Extension" : label.trim();
        UUID id = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO extension_token (id, user_id, token_hash, label) VALUES (?, ?, ?, ?)",
                id, userId, tokenHash, cleanLabel
        );
        return new CreatedToken(id, cleanLabel, plaintext);
    }

    public List<Map<String, Object>> listTokens(UUID userId) {
        return jdbcTemplate.queryForList(
                """
                SELECT id, label, created_at, revoked_at
                FROM extension_token
                WHERE user_id = ?
                ORDER BY created_at DESC
                """,
                userId
        );
    }

    @Transactional
    public void revokeTokens(UUID userId, UUID tokenId) {
        if (tokenId != null) {
            jdbcTemplate.update(
                    """
                    UPDATE extension_token
                    SET revoked_at = CURRENT_TIMESTAMP
                    WHERE id = ? AND user_id = ? AND revoked_at IS NULL
                    """,
                    tokenId, userId
            );
        } else {
            jdbcTemplate.update(
                    """
                    UPDATE extension_token
                    SET revoked_at = CURRENT_TIMESTAMP
                    WHERE user_id = ? AND revoked_at IS NULL
                    """,
                    userId
            );
        }
    }

    public Optional<UUID> authenticate(String rawToken) {
        if (rawToken == null || !rawToken.startsWith(TOKEN_PREFIX)) {
            return Optional.empty();
        }
        String hash = TokenCryptoService.sha256Hex(rawToken);
        List<UUID> users = jdbcTemplate.queryForList(
                """
                SELECT user_id
                FROM extension_token
                WHERE token_hash = ? AND revoked_at IS NULL
                """,
                UUID.class, hash
        );
        return users.isEmpty() ? Optional.empty() : Optional.of(users.get(0));
    }

    public record CreatedToken(UUID id, String label, String token) {}
}
