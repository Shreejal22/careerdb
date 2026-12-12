package com.careerdb.application;

import com.careerdb.application.ApplicationMetricsService.CompanyResponseStatsDto;
import com.careerdb.application.ApplicationMetricsService.ResponseTimeSummary;
import com.careerdb.application.ApplicationService.ClickRecordResult;
import com.careerdb.application.dto.FunnelDto;
import com.careerdb.application.dto.KaplanMeierPointDto;
import com.careerdb.application.dto.SourceMetricDto;
import com.careerdb.auth.UserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
public class ApplicationController {

    private final ApplicationService applicationService;
    private final ApplicationMetricsService metricsService;

    public ApplicationController(ApplicationService applicationService, ApplicationMetricsService metricsService) {
        this.applicationService = applicationService;
        this.metricsService = metricsService;
    }

    // --- Job Sources & Click Tracking ---

    @GetMapping("/api/sources")
    public ResponseEntity<List<Map<String, Object>>> getSources(@AuthenticationPrincipal UserPrincipal principal) {
        requireUser(principal);
        return ResponseEntity.ok(applicationService.getActiveSources());
    }

    @PostMapping("/api/sources/{sourceId}/click")
    public ResponseEntity<ClickRecordResult> recordClick(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID sourceId
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.status(HttpStatus.CREATED).body(applicationService.recordSourceClick(userId, sourceId));
    }

    @GetMapping({"/api/go/{sourceId}", "/go/{sourceId}"})
    public ResponseEntity<Void> redirectToSource(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID sourceId
    ) {
        String targetUrl;
        if (principal != null) {
            targetUrl = applicationService.recordSourceClick(principal.id(), sourceId).redirectUrl();
        } else {
            targetUrl = applicationService.getSourceBaseUrl(sourceId);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, URI.create(targetUrl).toString())
                .build();
    }

    @GetMapping("/api/applications/click-prompts")
    public ResponseEntity<List<Map<String, Object>>> getClickPrompts(
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(applicationService.getUnresolvedClickPrompts(userId));
    }

    @PostMapping("/api/applications/click-prompts/{clickId}/resolve")
    public ResponseEntity<Void> resolveClickPrompt(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID clickId,
            @Valid @RequestBody ResolveClickRequest body
    ) {
        UUID userId = requireUser(principal);
        applicationService.resolveClickPrompt(userId, clickId, body.outcome(), body.applicationId());
        return ResponseEntity.noContent().build();
    }

    // --- Resume Versions ---

    @GetMapping("/api/resume-versions")
    public ResponseEntity<List<Map<String, Object>>> getResumeVersions(
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(applicationService.getResumeVersions(userId));
    }

    @PostMapping("/api/resume-versions")
    public ResponseEntity<Map<String, Object>> createResumeVersion(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody CreateResumeVersionRequest body
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(applicationService.createResumeVersion(userId, body.label()));
    }

    // --- Application CRUD ---

    @PostMapping("/api/applications")
    public ResponseEntity<Map<String, UUID>> createApplication(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody CreateApplicationRequest body
    ) {
        UUID userId = requireUser(principal);

        UUID appId = applicationService.createApplication(
                userId,
                body.companyId(),
                body.companyName(),
                body.roleId(),
                body.roleName(),
                body.sourceId(),
                body.resumeVersionId(),
                body.appliedDate(),
                body.notes(),
                body.companyCategory(),
                Boolean.TRUE.equals(body.shareOptIn())
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", appId));
    }

    @PatchMapping("/api/applications/{appId}/status")
    public ResponseEntity<Void> updateStatus(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody UpdateStatusRequest body
    ) {
        UUID userId = requireUser(principal);
        applicationService.updateStatus(userId, appId, body.status(), "MANUAL");
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/api/applications/{appId}")
    public ResponseEntity<Void> deleteApplication(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID appId
    ) {
        UUID userId = requireUser(principal);
        applicationService.deleteApplication(userId, appId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/applications")
    public ResponseEntity<List<Map<String, Object>>> getUserApplications(
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(applicationService.getUserApplications(userId));
    }

    // --- Metrics ---

    @GetMapping("/api/applications/metrics")
    public ResponseEntity<List<SourceMetricDto>> getGroupedMetrics(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(defaultValue = "site") String groupBy,
            @RequestParam(defaultValue = "30") int windowDays,
            @RequestParam(defaultValue = "30") int minSample
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(
                metricsService.getGroupedMetrics(userId, groupBy, LocalDate.now(), windowDays, minSample)
        );
    }

    @GetMapping("/api/applications/metrics/sources")
    public ResponseEntity<List<SourceMetricDto>> getSourceMetrics(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(defaultValue = "30") int windowDays,
            @RequestParam(defaultValue = "30") int minSample
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(metricsService.getSourceMetrics(userId, LocalDate.now(), windowDays, minSample));
    }

    @GetMapping("/api/applications/metrics/funnel")
    public ResponseEntity<FunnelDto> getFunnel(@AuthenticationPrincipal UserPrincipal principal) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(metricsService.getFunnel(userId));
    }

    @GetMapping("/api/applications/metrics/kaplan-meier")
    public ResponseEntity<List<KaplanMeierPointDto>> getKaplanMeier(@AuthenticationPrincipal UserPrincipal principal) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(metricsService.getKaplanMeier(userId));
    }

    @GetMapping("/api/applications/metrics/response-time")
    public ResponseEntity<ResponseTimeSummary> getResponseTime(@AuthenticationPrincipal UserPrincipal principal) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(metricsService.getResponseTimeSummary(userId, LocalDate.now()));
    }

    @GetMapping({"/api/companies/{companyId}/response-stats", "/companies/{companyId}/response-stats"})
    public ResponseEntity<CompanyResponseStatsDto> getCompanyResponseStats(@PathVariable UUID companyId) {
        return ResponseEntity.ok(metricsService.getCompanyOptInStats(companyId));
    }

    private static UUID requireUser(UserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal.id();
    }

    public record CreateApplicationRequest(
            UUID companyId,
            String companyName,
            UUID roleId,
            String roleName,
            @NotNull UUID sourceId,
            UUID resumeVersionId,
            @NotNull LocalDate appliedDate,
            String notes,
            String companyCategory,
            Boolean shareOptIn
    ) {}

    public record UpdateStatusRequest(
            @NotBlank String status
    ) {}

    public record CreateResumeVersionRequest(
            @NotBlank String label
    ) {}

    public record ResolveClickRequest(
            @NotBlank String outcome,
            UUID applicationId
    ) {}
}