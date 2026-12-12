package com.careerdb.capture;

import com.careerdb.application.ApplicationService;
import com.careerdb.auth.UserPrincipal;
import com.careerdb.capture.ExtensionTokenService.CreatedToken;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
public class ExtensionController {

    private final ExtensionTokenService tokenService;
    private final ApplicationService applicationService;
    private final ApplicationMatcherService matcherService;
    private final JdbcTemplate jdbcTemplate;

    public ExtensionController(
            ExtensionTokenService tokenService,
            ApplicationService applicationService,
            ApplicationMatcherService matcherService,
            JdbcTemplate jdbcTemplate
    ) {
        this.tokenService = tokenService;
        this.applicationService = applicationService;
        this.matcherService = matcherService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostMapping("/api/extension/token")
    public ResponseEntity<CreatedToken> createToken(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestBody(required = false) CreateExtensionTokenRequest body
    ) {
        UUID userId = requireUser(principal);
        String label = body != null ? body.label() : null;
        return ResponseEntity.status(HttpStatus.CREATED).body(tokenService.issueToken(userId, label));
    }

    @GetMapping("/api/extension/tokens")
    public ResponseEntity<List<Map<String, Object>>> listTokens(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(tokenService.listTokens(requireUser(principal)));
    }

    @DeleteMapping("/api/extension/token")
    public ResponseEntity<Void> revokeToken(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) UUID tokenId
    ) {
        tokenService.revokeTokens(requireUser(principal), tokenId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/applications/ingest")
    public ResponseEntity<Map<String, Object>> ingestFromExtension(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody IngestApplicationRequest body
    ) {
        UUID userId = requireUser(principal);
        LocalDate appliedDate = parseAppliedDate(body.timestamp());

        String company = body.company() == null ? "" : body.company().trim();
        String role = body.role() == null ? "" : body.role().trim();

        if (company.isBlank() || role.isBlank()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("site", body.site().trim());
            payload.put("companyName", company);
            payload.put("roleTitle", role);
            payload.put("url", sanitizeUrl(body.url()));
            payload.put("receivedDate", appliedDate.toString());
            payload.put("targetStatus", "APPLIED");
            UUID reviewId = matcherService.insertReviewItem(userId, "APPLICATION_MATCH", "EXTENSION", payload);
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                    "status", "QUEUED_FOR_REVIEW",
                    "reviewItemId", reviewId
            ));
        }

        Optional<UUID> duplicate = matcherService.findRecentDuplicate(userId, company, role, appliedDate);
        if (duplicate.isPresent()) {
            return ResponseEntity.ok(Map.of(
                    "status", "DUPLICATE",
                    "applicationId", duplicate.get()
            ));
        }

        UUID sourceId = resolveSourceId(body.site());
        String notes = "Captured via extension (" + body.site().trim() + ") " + sanitizeUrl(body.url());
        UUID appId = applicationService.createApplication(
                userId,
                null,
                company,
                null,
                role,
                sourceId,
                null,
                appliedDate,
                notes.trim(),
                "OTHER",
                false,
                "EXTENSION"
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "status", "LOGGED",
                "applicationId", appId
        ));
    }

    private UUID resolveSourceId(String site) {
        if (site != null && !site.isBlank()) {
            List<UUID> matches = jdbcTemplate.queryForList(
                    "SELECT id FROM job_source WHERE active = TRUE AND LOWER(name) LIKE '%' || LOWER(?) || '%' LIMIT 1",
                    UUID.class, site.trim()
            );
            if (!matches.isEmpty()) {
                return matches.get(0);
            }
        }
        return jdbcTemplate.queryForObject(
                "SELECT id FROM job_source WHERE active = TRUE ORDER BY (name = 'Direct') DESC, name ASC LIMIT 1",
                UUID.class
        );
    }

    private static LocalDate parseAppliedDate(String rawTimestamp) {
        if (rawTimestamp == null || rawTimestamp.isBlank()) {
            return LocalDate.now();
        }
        try {
            return Instant.parse(rawTimestamp.trim()).atZone(ZoneOffset.UTC).toLocalDate();
        } catch (Exception ignored) {
            try {
                return LocalDate.parse(rawTimestamp.trim().substring(0, 10));
            } catch (Exception ignored2) {
                return LocalDate.now();
            }
        }
    }

    private static String sanitizeUrl(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        int q = url.indexOf('?');
        return q > 0 ? url.substring(0, q) : url;
    }

    private static UUID requireUser(UserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal.id();
    }

    public record CreateExtensionTokenRequest(String label) {}

    public record IngestApplicationRequest(
            @NotBlank String site,
            String company,
            String role,
            String url,
            String timestamp
    ) {}
}
