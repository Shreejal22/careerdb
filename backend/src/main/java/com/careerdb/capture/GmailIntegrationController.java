package com.careerdb.capture;

import com.careerdb.auth.UserPrincipal;
import com.careerdb.capture.GmailIntegrationService.SyncResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/integrations/gmail")
public class GmailIntegrationController {

    private final GmailIntegrationService gmailService;
    private final String frontendUrl;

    public GmailIntegrationController(
            GmailIntegrationService gmailService,
            @Value("${careerdb.capture.frontend-url:http://localhost:5173}") String frontendUrl
    ) {
        this.gmailService = gmailService;
        this.frontendUrl = frontendUrl;
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getStatus(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(gmailService.getStatus(requireUser(principal)));
    }

    @GetMapping("/authorize")
    public ResponseEntity<Map<String, String>> authorize(@AuthenticationPrincipal UserPrincipal principal) {
        UUID userId = requireUser(principal);
        String url = gmailService.buildAuthorizationUrl(userId);
        return ResponseEntity.ok(Map.of("authorizationUrl", url));
    }

    @GetMapping("/callback")
    public ResponseEntity<?> callback(
            @RequestParam String code,
            @RequestParam String state,
            @RequestHeader(value = HttpHeaders.ACCEPT, defaultValue = "") String accept
    ) {
        gmailService.handleCallback(code, state);
        if (accept.contains("application/json")) {
            return ResponseEntity.ok(Map.of("connected", true));
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, URI.create(frontendUrl + "/settings?gmail=connected").toString())
                .build();
    }

    @PostMapping("/sync")
    public ResponseEntity<SyncResult> sync(@AuthenticationPrincipal UserPrincipal principal) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(gmailService.syncMessages(userId));
    }

    @PatchMapping("/preferences")
    public ResponseEntity<Map<String, Object>> updatePreferences(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestBody GmailPreferencesRequest body
    ) {
        UUID userId = requireUser(principal);
        gmailService.setAutoLogApplications(userId, Boolean.TRUE.equals(body.autoLogApplications()));
        return ResponseEntity.ok(gmailService.getStatus(userId));
    }

    @DeleteMapping
    public ResponseEntity<Void> disconnect(@AuthenticationPrincipal UserPrincipal principal) {
        UUID userId = requireUser(principal);
        gmailService.disconnectAndDeleteAll(userId);
        return ResponseEntity.noContent().build();
    }

    private static UUID requireUser(UserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal.id();
    }

    public record GmailPreferencesRequest(Boolean autoLogApplications) {}
}
